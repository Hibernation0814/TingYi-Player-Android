#include "jnihead.h"
#include "whisper.h"
#include <mutex>

namespace {
std::once_flag setup;
std::mutex initMutex;
bool abortDecode(void *token) {return static_cast<std::atomic<bool>*>(token)->load(std::memory_order_relaxed);}
struct Reader {FILE *f;size_t remaining;};
struct Speech {
    whisper_context *ctx=nullptr;
    int threads;
    std::atomic<bool> stopped{false};
    ~Speech(){if(ctx)whisper_free(ctx);}
};
size_t readBlock(void *opaque,void *out,size_t n){
    auto *s=static_cast<Reader*>(opaque);
    size_t got=fread(out,1,std::min(n,s->remaining),s->f);
    s->remaining-=got;return got;
}
bool atEnd(void *opaque){
    auto *s=static_cast<Reader*>(opaque);return !s->remaining||feof(s->f)||ferror(s->f);
}
void closeBlock(void *){}
void quiet(enum ggml_log_level,const char*,void*){}
}
extern "C" JNIEXPORT jlong JNICALL Java_cn_tingyi_player_Speech_open(
 JNIEnv *e,jclass,jbyteArray path,jlong offset,jlong size,jint threads) {
    try {
        std::call_once(setup,[]{whisper_log_set(quiet,nullptr);});
        auto f=openAt(str(e,path),offset);
        if (size<=0) throw std::runtime_error("Empty model");
        Reader reader{f.get(),static_cast<size_t>(size)};
        whisper_model_loader loader{&reader,readBlock,atEnd,closeBlock};
        auto data=std::make_unique<Speech>();
        data->threads=std::clamp((int)threads,1,6);
        auto cp=whisper_context_default_params();cp.use_gpu=false;cp.flash_attn=true;
        {std::lock_guard<std::mutex> guard(initMutex);data->ctx=whisper_init_with_params(&loader,cp);}
        if(!data->ctx) throw std::runtime_error("ASR model initialization failed");
        return reinterpret_cast<jlong>(data.release());
    }catch(...){error(e,"ASR load error");return 0;}
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_cn_tingyi_player_Speech_decode(
 JNIEnv *e,jclass,jlong handle,jfloatArray audio,jbyteArray language,jbyteArray vadPath,jboolean detail){
    try {
        auto *d=reinterpret_cast<Speech*>(handle);
        if(!d||!d->ctx||!audio||d->stopped)return bytes(e,"");
        int n=e->GetArrayLength(audio);
        if(n<1600||n>16000*140)return bytes(e,"");
        std::vector<float> x(n);
        e->GetFloatArrayRegion(audio,0,n,x.data());
        float peak=0; double energy=0;int active=0;
        for(float v:x){peak=std::max(peak,std::abs(v));energy+=v*v;if(std::abs(v)>.00012f)++active;}
        if(peak<.0002f || active<480 || d->stopped)return bytes(e,"");
        if(peak<.45f){
            float gain=std::min(12.f,.64f/peak);
            for(float &v:x)v*=gain;
        }
        std::string lang=str(e,language),vad=str(e,vadPath);
        auto p=whisper_full_default_params(detail?WHISPER_SAMPLING_BEAM_SEARCH:WHISPER_SAMPLING_GREEDY);
        p.n_threads=d->threads;p.translate=false;p.language=lang.empty()?"auto":lang.c_str();
        p.print_special=p.print_progress=p.print_realtime=p.print_timestamps=false;
        p.no_context=true;p.n_max_text_ctx=0;p.single_segment=false;
        p.token_timestamps=true;p.max_len=68;p.split_on_word=true;
        p.greedy.best_of=1;p.beam_search.beam_size=3;
        p.temperature=0;p.temperature_inc=0;p.no_speech_thold=.58f;
        p.suppress_blank=true;p.suppress_nst=true;
        p.abort_callback=abortDecode;p.abort_callback_user_data=&d->stopped;
        p.vad=!vad.empty();
        p.vad_model_path=vad.c_str();
        p.vad_params=whisper_vad_default_params();
        p.vad_params.threshold=detail?.18f:.33f;
        p.vad_params.min_speech_duration_ms=detail?120:195;
        p.vad_params.min_silence_duration_ms=400;
        p.vad_params.speech_pad_ms=260;
        p.vad_params.max_speech_duration_s=25.0f;
        p.vad_params.samples_overlap=.09f;
        int rc=whisper_full(d->ctx,p,x.data(),n);
        if(d->stopped)return bytes(e,"");
        if(rc!=0)throw std::runtime_error("ASR computation failed");
        int count=whisper_full_n_segments(d->ctx);
        if(count<=0)return bytes(e,"");
        int id=whisper_full_lang_id(d->ctx);
        const char *tag=id>=0?whisper_lang_str(id):nullptr;
        std::string out=tag?tag:"und";out.push_back('\n');
        for(int i=0;i<count;i++){
            auto a=whisper_full_get_segment_t0(d->ctx,i)*10;
            auto b=whisper_full_get_segment_t1(d->ctx,i)*10;
            float silence=whisper_full_get_segment_no_speech_prob(d->ctx,i);
            int nTok=whisper_full_n_tokens(d->ctx,i);
            double sum=0;int used=0;
            for(int j=0;j<nTok;j++){
                auto token=whisper_full_get_token_data(d->ctx,i,j);
                if(token.id<whisper_token_eot(d->ctx)){sum+=token.p;used++;}
            }
            float prob=used?float(sum/used):0;
            if(!used || (silence>.70f && prob<.7f) || prob<.18f)continue;
            const char *raw=whisper_full_get_segment_text(d->ctx,i);
            if(!raw||!*raw)continue;
            std::string t(raw);
            for(auto &c:t)if(c=='\r'||c=='\n'||c=='\t')c=' ';
            out+=std::to_string(a)+"\t"+std::to_string(b)+"\t"+std::to_string((int)(prob*100))+"\t"+t+"\n";
        }
        return bytes(e,out);
    } catch(...){error(e,"ASR decode error");return nullptr;}
}
extern "C" JNIEXPORT void JNICALL Java_cn_tingyi_player_Speech_cancel(JNIEnv*,jclass,jlong h){
    if(h)reinterpret_cast<Speech*>(h)->stopped=true;
}
extern "C" JNIEXPORT void JNICALL Java_cn_tingyi_player_Speech_free(JNIEnv*,jclass,jlong h){delete reinterpret_cast<Speech*>(h);}
