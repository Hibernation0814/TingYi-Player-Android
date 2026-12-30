#include "jnihead.h"
#include "llama.h"
#include <mutex>

namespace {
std::once_flag once;
void quiet(enum ggml_log_level,const char*,void*){}
bool cancelled(void* value){return static_cast<std::atomic<bool>*>(value)->load(std::memory_order_relaxed);}
struct Translator{
    std::atomic<bool> stopNow{false};
    File file{nullptr,fclose};
    llama_model *m=nullptr;
    llama_context *ctx=nullptr;
    const llama_vocab *v=nullptr;
    std::vector<llama_token> previous;
    ~Translator(){if(ctx)llama_free(ctx); if(m)llama_model_free(m);}
    std::vector<llama_token> tokens(const std::string &text,bool special){
        std::vector<llama_token> x(text.size()+24);
        int n=llama_tokenize(v,text.c_str(),static_cast<int>(text.size()),x.data(),static_cast<int>(x.size()),false,special);
        if(n<0)throw std::runtime_error("Tokenization error");
        x.resize(n);return x;
    }
    bool forward(llama_token *x,int count){
        for(int i=0;i<count;i+=160){
            if(stopNow)return false;
            auto b=llama_batch_get_one(x+i,std::min(160,count-i));
            if(llama_decode(ctx,b)!=0){
                if(stopNow)return false;
                throw std::runtime_error("Cannot decode translation");
            }
        }
        return true;
    }
    std::vector<llama_token> prompt(){
        return tokens("<｜hy_begin▁of▁sentence｜><｜hy_User｜>将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释：\n\n",true);
    }
    // A single llama_decode reads the quantized weights for several independent
    // subtitles. Each lane has its own positions, KV history and repeat penalty.
    // Only the invariant system prompt can be shared. Never concatenate cues.
    static constexpr int LANES=4;
    using Sampler=std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)>;
    Sampler sampler(){
        Sampler s(llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
        llama_sampler_chain_add(s.get(),llama_sampler_init_top_k(20));
        llama_sampler_chain_add(s.get(),llama_sampler_init_penalties(llama_vocab_n_tokens(v),48,1.04f,0,0));
        llama_sampler_chain_add(s.get(),llama_sampler_init_greedy());
        return s;
    }
    struct Batch {
        static constexpr int CAP=160;
        llama_token tokens[CAP];
        llama_pos positions[CAP];
        int32_t counts[CAP];
        llama_seq_id ids[CAP];
        llama_seq_id *seqs[CAP];
        int8_t outputs[CAP];
        int n=0;
        int add(llama_token token,int pos,int id,bool last){
            if(n>=CAP)throw std::runtime_error("Batch overflow");
            tokens[n]=token;positions[n]=pos;counts[n]=1;ids[n]=id;
            seqs[n]=&ids[n];outputs[n]=last?1:0;return n++;
        }
        llama_batch pack(){
            llama_batch b{};
            b.n_tokens=n;b.token=tokens;b.pos=positions;b.n_seq_id=counts;b.seq_id=seqs;b.logits=outputs;
            return b;
        }
    };
    std::vector<std::string> many(const std::vector<std::string>& input,const std::vector<int>& limits){
        const int count=(int)input.size();
        std::vector<std::string> result(count);
        if(stopNow||!count)return result;
        auto sequential=[&](){
            for(int i=0;i<count&&!stopNow;i++)result[i]=run(input[i],limits[i]);
            return result;
        };
        if(count==1||count>LANES)return sequential();
        auto mem=llama_get_memory(ctx);
        auto prefix=prompt();
        auto suffix=tokens("<｜hy_Assistant｜>",true);
        std::vector<Sampler> chains;
        int indexes[LANES],pos[LANES],remaining[LANES];
        Batch b;
        int capacity=(int)prefix.size();
        for(int i=0;i<count;i++){
            auto row=tokens(input[i],false);
            row.insert(row.end(),suffix.begin(),suffix.end());
            remaining[i]=std::clamp(limits[i],12,230);
            capacity+=(int)row.size()+remaining[i];
            if(capacity>=(int)llama_n_ctx(ctx)||b.n+(int)row.size()>Batch::CAP||input[i].empty())return sequential();
            pos[i]=(int)prefix.size();
            for(size_t j=0;j<row.size();j++)indexes[i]=b.add(row[j],pos[i]++,i,j+1==row.size());
            chains.push_back(sampler());
        }
        auto recover=[&](){
            previous.clear();
            llama_memory_clear(mem,false);
            return sequential();
        };
        bool keep=previous.size()>=prefix.size()&&std::equal(prefix.begin(),prefix.end(),previous.begin());
        previous.clear();
        if(!keep||!llama_memory_seq_rm(mem,0,(llama_pos)prefix.size(),-1)){
            llama_memory_clear(mem,false);
            if(!forward(prefix.data(),(int)prefix.size()))return result;
        }
        for(int i=1;i<count;i++)llama_memory_seq_cp(mem,0,i,0,(llama_pos)prefix.size());
        while(b.n>0&&!stopNow){
            if(llama_decode(ctx,b.pack())!=0)return recover();
            b.n=0;
            for(int i=0;i<count&&!stopNow;i++){
                int index=indexes[i];if(index<0)continue;
                indexes[i]=-1;
                auto token=llama_sampler_sample(chains[i].get(),ctx,index);
                if(llama_vocab_is_eog(v,token))continue;
                char piece[1024];int n=llama_token_to_piece(v,token,piece,sizeof(piece),0,false);
                if(n<=0)continue;
                result[i].append(piece,n);
                if(result[i].find('\n')!=std::string::npos&&result[i].size()>9)continue;
                if(--remaining[i]<=0){result[i].clear();continue;}
                indexes[i]=b.add(token,pos[i]++,i,true);
            }
        }
        for(int i=1;i<count;i++){
            if(!llama_memory_seq_rm(mem,i,0,-1))return recover();
        }
        previous=prefix;
        return result;
    }
    std::string run(std::string input,int lim){
        if(stopNow || input.empty())return {};
        auto x=prompt();
        auto content=tokens(input,false),suffix=tokens("<｜hy_Assistant｜>",true);
        x.insert(x.end(),content.begin(),content.end()); x.insert(x.end(),suffix.begin(),suffix.end());
        lim=std::clamp(lim,12,230);
        if(x.size()+lim>=llama_n_ctx(ctx))return {};
        size_t shared=0;
        while(shared<previous.size() && shared+1<x.size() && previous[shared]==x[shared])++shared;
        if(!shared || !llama_memory_seq_rm(llama_get_memory(ctx),0,static_cast<llama_pos>(shared),-1)){
            llama_memory_clear(llama_get_memory(ctx),false);
            shared=0;
        }
        previous.clear();
        if(!forward(x.data()+shared,int(x.size()-shared)))return {};
        previous=x;
        auto single=sampler();
        auto *chain=single.get();
        std::string result;
        for(int j=0;j<lim&&!stopNow;j++){
            auto token=llama_sampler_sample(chain,ctx,-1);
            if(llama_vocab_is_eog(v,token)) return result;
            char buffer[1024];
            int len=llama_token_to_piece(v,token,buffer,sizeof(buffer),0,false);
            if(len<=0)return result;
            result.append(buffer,len);
            if(result.find('\n')!=std::string::npos && result.size()>9)break;
            if(!forward(&token,1))return {};
            if(j+1==lim)return {};
        }
        return stopNow?"":result;
    }
};
}
extern "C" JNIEXPORT jlong JNICALL Java_cn_tingyi_player_Translation_open(
 JNIEnv *e,jclass,jbyteArray path,jlong offset,jint threads){
    try{
        std::call_once(once,[](){llama_log_set(quiet,nullptr);llama_backend_init();});
        auto data=std::make_unique<Translator>();
        data->file=openAt(str(e,path),offset);
        auto mp=llama_model_default_params();
        mp.n_gpu_layers=0;mp.load_mode=(offset%32==0)?LLAMA_LOAD_MODE_MMAP:LLAMA_LOAD_MODE_NONE;
        mp.progress_callback=[](float,void* token){return !cancelled(token);};
        mp.progress_callback_user_data=&data->stopNow;
        data->m=llama_model_load_from_file_ptr(data->file.get(),mp);
        if(!data->m)throw std::runtime_error("Cannot open translation model");
        auto cp=llama_context_default_params();
        cp.n_ctx=768;cp.n_batch=192;cp.n_ubatch=160;cp.n_seq_max=Translator::LANES;cp.kv_unified=true;
        cp.n_threads=cp.n_threads_batch=std::clamp((int)threads,1,6);
        cp.abort_callback=cancelled;cp.abort_callback_data=&data->stopNow;
        data->ctx=llama_init_from_model(data->m,cp);
        if(!data->ctx)throw std::runtime_error("Cannot initialize translator");
        data->v=llama_model_get_vocab(data->m);
        return reinterpret_cast<jlong>(data.release());
    }catch(...){error(e,"Translation load error");return 0;}
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_cn_tingyi_player_Translation_run(
 JNIEnv *e,jclass,jlong h,jbyteArray src,jint limit){
    try{
        auto *d=reinterpret_cast<Translator*>(h);
        if(!d||d->stopNow)return bytes(e,"");
        return bytes(e,d->run(str(e,src),limit));
    } catch(...){error(e,"Translation failed");return nullptr;}
}
extern "C" JNIEXPORT jobjectArray JNICALL Java_cn_tingyi_player_Translation_runBatch(
 JNIEnv *e,jclass,jlong h,jobjectArray src,jintArray limits){
    try{
        auto *d=reinterpret_cast<Translator*>(h);
        if(!d||!src||!limits)throw std::runtime_error("Invalid batch");
        int n=e->GetArrayLength(src);
        if(n<1||n>Translator::LANES||e->GetArrayLength(limits)!=n)throw std::runtime_error("Invalid batch size");
        jint values[Translator::LANES];
        e->GetIntArrayRegion(limits,0,n,values);
        std::vector<int> lengths(values,values+n);
        std::vector<std::string> input;
        for(int i=0;i<n;i++){
            auto value=static_cast<jbyteArray>(e->GetObjectArrayElement(src,i));
            if(e->ExceptionCheck())return nullptr;
            input.push_back(str(e,value));e->DeleteLocalRef(value);
        }
        auto output=d->many(input,lengths);
        auto cls=e->FindClass("[B");
        if(!cls)return nullptr;
        auto result=e->NewObjectArray(n,cls,nullptr);
        if(!result)return nullptr;
        for(int i=0;i<n;i++){
            auto s=bytes(e,output[i]);if(!s)return nullptr;
            e->SetObjectArrayElement(result,i,s);e->DeleteLocalRef(s);
            if(e->ExceptionCheck())return nullptr;
        }
        return result;
    }catch(...){error(e,"Translation batch failed");return nullptr;}
}
extern "C" JNIEXPORT void JNICALL Java_cn_tingyi_player_Translation_cancel(JNIEnv*,jclass,jlong h){
    if(h)reinterpret_cast<Translator*>(h)->stopNow=true;
}
extern "C" JNIEXPORT void JNICALL Java_cn_tingyi_player_Translation_free(JNIEnv*,jclass,jlong h){delete reinterpret_cast<Translator*>(h);}
