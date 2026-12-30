package cn.tingyi.player;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Format only. No files, video metadata, external URLs or account data. */
final class IndexTranslate {
    private IndexTranslate(){}
    static final String ENDPOINT="https://index-translate.bilibili.com/v1/chat/completions";
    static final String MODEL="Index-Translate-35B-A3B";
    static final String SAMPLE="次の列車は8時20分に到着します。";
    private static final Pattern LABEL=Pattern.compile("[\\[［]([1-9][0-9]?)[\\]］][ \\t]*(.*)");
    private static final Pattern BLOCKED=Pattern.compile("[\\r\\n\\x85\\x{2028}\\x{2029}\\x00-\\x08\\x0b-\\x1f]|<\\||\\|>|[\\[［][0-9]{1,3}[\\]］]");
    private static final Pattern BAD=Pattern.compile("[<>�]|^(?:译文|翻译结果|以下是译文)[：:]|[\\x{D800}-\\x{DFFF}]");
    static boolean eligible(String s){return !s.isEmpty()&&s.length()<=420&&!BLOCKED.matcher(s).find();}
    static int cost(String text){
        int size=text.length()+1;
        for(int i=0;i<text.length();i++)if(text.charAt(i)>127)return size;
        return (size+1)/2;
    }
    static long timeout(List<String> lines){
        long ms=12000;
        for(String line:lines)ms+=43L*line.length();
        return Math.min(28000,ms);
    }
    private static String language(String lc){
        switch(lc){
            case "ja":return "日语";
            case "en":return "英语";
            case "ko":return "韩语";
            case "fr":return "法语";
            case "de":return "德语";
            case "es":return "西班牙语";
            case "ru":return "俄语";
            case "it":return "意大利语";
            case "pt":return "葡萄牙语";
            case "th":return "泰语";
            case "vi":return "越南语";
            case "ar":return "阿拉伯语";
            default:return "";
        }
    }
    static byte[] encode(String code,List<String> lines)throws JSONException {
        if(lines.isEmpty()||lines.size()>12)throw new JSONException("size");
        StringBuilder prompt=new StringBuilder("请将以下").append(language(code)).append(
            "字幕翻译成简体中文。结合上下文，表达自然简洁，保留阿拉伯数字、专有名词和否定语义。逐行翻译，严格保留每行开头的方括号编号和顺序，不合并，不拆分。只输出带编号的译文，不要解释。\n");
        int k=0;
        for(String row:lines){
            if(!eligible(row))throw new JSONException("row");
            // Restore the boundary before a number without changing the original subtitle.
            if("ja".equals(code))row=row.replaceFirst("^((?:どちらも|いずれも|双方とも|両方とも|両[一-鿿]{1,4}とも|[一二三四五六七八九十0-9]{1,3}(?:人|台|つ|件|名|社|本|組)とも))(?=[0-9０-９])","$1、");
            prompt.append("\n[").append(++k).append("] ").append(row);
        }
        JSONObject message=new JSONObject().put("role","user").put("content",prompt.toString());
        return new JSONObject().put("model",MODEL).put("messages",new JSONArray().put(message))
            .put("temperature",0).put("max_tokens",1024).put("stream",false)
            .put("chat_template_kwargs",new JSONObject().put("enable_thinking",false))
            .toString().getBytes(StandardCharsets.UTF_8);
    }
    // Gaps are safe only if each remaining row has its own unambiguous number.
    // A wrong order, duplicate ID, unnumbered row or truncated answer rejects the batch.
    static List<String> parse(String json,int size)throws JSONException{
        if(size<1||size>12)return null;
        JSONObject result=new JSONObject(json);
        if(!MODEL.equals(result.optString("model"))||!result.isNull("error"))return null;
        JSONArray choices=result.getJSONArray("choices");
        if(choices.length()!=1)return null;
        JSONObject first=choices.getJSONObject(0);
        if(!"stop".equals(first.optString("finish_reason")))return null;
        JSONObject msg=first.getJSONObject("message");
        if(!"assistant".equals(msg.optString("role"))||!msg.isNull("refusal")||!msg.isNull("tool_calls")
                ||!(msg.opt("content") instanceof String))return null;
        String text=msg.getString("content").trim();
        if(text.isEmpty()||text.length()>20000)return null;
        ArrayList<String> out=new ArrayList<>(Collections.nCopies(size,""));
        int last=0,valid=0;
        for(String row:text.split("\\r?\\n")){
            if(row.trim().isEmpty())continue;
            Matcher m=LABEL.matcher(row.trim());
            if(!m.matches())return null;
            int number=Integer.parseInt(m.group(1));
            if(number<=last||number>size)return null;
            last=number;
            String value=m.group(2).trim();
            if(BLOCKED.matcher(value).find())return null;
            if(!value.isEmpty()&&value.length()<=1400&&!BAD.matcher(value).find()){
                out.set(number-1,value);valid++;
            }
        }
        return valid==0?null:out;
    }
}