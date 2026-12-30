package cn.tingyi.player;

import java.util.*;
import java.util.regex.*;
import java.text.Normalizer;
import static cn.tingyi.player.Captions.*;

/** Reassemble phrases at word breaks. Never modify source cues or imported times. */
final class Phrases {
    private static final Pattern END=Pattern.compile("[。？！!?…][”’」』\"）)]*$|(?<!\\d)\\.[”’\\\")]*$");
    private static final Pattern JA_END=Pattern.compile("(?:ま(?:した|せん|す)|です|でした|ください|だろう|でしょう|だよ|だね|だった|ない|ませんでした|だな|じゃん|だってば|なさい|よね|そうだ|ている|がとう|さようなら)[ねよか]?$");
    private static final Pattern CONNECT=Pattern.compile("^(?:となり|になりますが|ですが|のみを|または|および|という|による|により|のため|に対|として|すると|てい(?:る|ます)|ません|ながら)");
    private static final Pattern TAIL=Pattern.compile("(?:[、，,;；のをがはへとでにもし]|から|けど|および|ので|ながら|という|ずに|ような|など|時点|たいと|したら|れば|ことで|ては|いた|にて|また|なら|まして|だったら|なのに|こそ|よって|ため|ますが|すると|しかし|ですから)$");
    private static final Pattern MODIFIER=Pattern.compile("(?:った|いた|した|えた|めた|られた|われた|った後の|を使う|を用いる|を行う|を含む|に関する|による)$");
    private static final Pattern NOUN=Pattern.compile("^(?:テスト|試験|実験|検証|調査|検査|分析|研究|比較|処理|測定|結果|事例|場合|方法|理由|データ|サンプル|サービス|システム|プロジェクト|トレーニング|インタビュー)");
    private static final Pattern ACTION=Pattern.compile("((?:試験|テスト|検証|実験|調査|検査|評価|確認|審査|分析|比較|測定|実装|修正|申請|工事|作業|点検|手術|訓練|処理|手続き|解析|設定|変更|予約|配信|更新|インストール|アップデート|バックアップ|チェック|リリース|ダウンロード|インタビュー|報告会)(?:を|は|も|については)(?:[、,\\s]|現時点では?|今のところ|まだ|別途|本日|すでに|既に|実際に|現在は?|今後|一度も|全く|特に){0,8})言っ(?=て(?:い|おり|おら|き|ま[いす]|くださ|から|み|ほし)|た(?:こと|結果|上で|際|ところ|後))");
    private static final Pattern TECH=Pattern.compile("機器|機能|端末|実機|動画|アプリ|ソフト|システム|データ|バージョン|Android|iOS|再生|画面|キーフレーム|開発|性能|製品|動作|検証|アップデート|映像|コード|ビルド",Pattern.CASE_INSENSITIVE);
    private static final Pattern NUM=Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern LATIN=Pattern.compile("[,;:–]$|\\b(?:a|the|an|to|that|but|for|at|and|or|of|from|with|is|will|are|can|have|has|this|no|not|didn['’]t|by|in|on|if)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern LETTER=Pattern.compile("\\p{L}");
    private static final Pattern SUSPICIOUS=Pattern.compile("\\d{2}|\\d[.:分秒時]|[A-Z]{2,}|[A-Za-z]{4,}|テスト|検証|再生速度|バージョン|アップデート");
    static boolean recheck(List<Cue> decoded){
        for(Cue row:decoded)if("ja".equals(row.lang)&&SUSPICIOUS.matcher(row.text).find())return true;
        return false;
    }
    static String plain(String s,String lang){
        String t=s.replaceAll("\\s+"," ").trim();
        return lang.equals("ja")?t.replaceAll("(?<=[ぁ-ヿ一-鿿。、]) +(?=[ぁ-ヿ一-鿿A-Za-z0-9])|(?<=[a-zA-Z0-9]) +(?=[ぁ-ヿ一-鿿])",""):t;
    }
    private static boolean connects(Cue prev,Cue row,String lc,boolean track){
        long gap=row.a-prev.b;
        String a=prev.text.trim(),b=row.text.trim();
        if(gap< -100||gap>(track?500:820)||a.isEmpty()||b.isEmpty()||a.equals(b)||END.matcher(a).find()
            ||b.matches("(?s)(?:[-—–>♪♫「『【（(]|.{1,8}[:：]\\s).*")||a.matches("(?s).*[」』】）)]$"))return false;
        if(lc.equals("ja")){
            if(CONNECT.matcher(b).find())return true;
            if(JA_END.matcher(a).find())return false;
            if(gap<=400&&MODIFIER.matcher(a).find()&&NOUN.matcher(b).find())return true;
            return TAIL.matcher(a).find()||(!track&&(prev.b-prev.a>=4800||a.length()>=21)&&gap<400);
        }
        if(lc.equals("ko"))return a.matches("(?s).*(?:[,，]|지만|에서|는데|거나|라서|하며|하고)$")&&gap<450;
        return LATIN.matcher(a).find()&&Character.isLowerCase(b.codePointAt(0))&&gap<500;
    }
    static String prepare(String text,String lc,boolean speech){
        if("ja".equals(lc)&&speech){
            if(!text.matches("(?s).*[「」『』“”\"].*"))text=ACTION.matcher(text).replaceAll("$1行っ");
            text=text.replace("アンドロイド版","Android版").replace("シャオミ","Xiaomi");
            if(JA_END.matcher(text).find())text+="。";
        }
        return text;
    }
    static final class Group {
        final ArrayList<Cue> rows=new ArrayList<>();
        final String lang;
        String original="",source="";
        Group(String lc){lang=lc;}
        void add(Cue row,boolean track){
            String text=plain(row.text,lang);
            if(!rows.isEmpty()&&!lang.equals("ja"))original+=" ";
            original+=text;rows.add(row);source=prepare(original,lang,!track);
        }
        boolean accepts(Cue row,String lc,boolean track){
            return lc.equals(lang)&&!chinese(lc)&&rows.size()<5&&row.b-rows.get(0).a<=17500
                    &&original.length()+row.text.length()<=(lc.equals("ja")?135:260)
                    &&connects(rows.get(rows.size()-1),row,lc,track);
        }
        boolean needsTranslation(){return !chinese(lang)&&LETTER.matcher(source).find();}
        List<Cue> display(String text,boolean track){
            if(track||rows.size()<2)return rows;
            boolean together=text.length()<=37&&rows.get(rows.size()-1).b-rows.get(0).a<=9400&&original.length()<=(lang.equals("ja")?56:100);
            for(int i=1;i<rows.size();i++)if(rows.get(i).a-rows.get(i-1).b>=750)together=false;
            if(together)return Collections.singletonList(new Cue(rows.get(0).a,rows.get(rows.size()-1).b,original,lang));
            ArrayList<Cue> compact=new ArrayList<>();
            for(Cue row:rows){
                if(!compact.isEmpty()){
                    int n=compact.size()-1;Cue prev=compact.get(n);
                    String combined=prev.text+(lang.equals("ja")?"":" ")+row.text;
                    if(row.b-prev.a<=9400&&row.a-prev.b<750&&combined.length()<=(lang.equals("ja")?52:98)
                         &&(!prev.text.matches("(?s).*(?:[,，、;；]|ますが|けれど|けれども|ので|ですが)$")||row.b-row.a<1500)
                         &&(text.length()<=39||Math.min(row.b-row.a,prev.b-prev.a)<2100||row.text.length()<7)){
                        compact.set(n,new Cue(prev.a,row.b,combined,lang));continue;
                    }
                }
                compact.add(row);
            }
            return compact;
        }
    }
    static List<Group> group(List<Cue> rows,boolean track,String selected){
        ArrayList<Group> units=new ArrayList<>();
        for(Cue row:rows){
            String lc=selected==null?row.lang:selected;
            if(lc==null||"und".equals(lc)||lc.isEmpty()||lc.equals("auto"))lc=guess(row.text);
            Group group=units.isEmpty()?null:units.get(units.size()-1);
            if(group==null||!group.accepts(row,lc,track)){group=new Group(lc);units.add(group);}
            group.add(row,track);
        }
        return units;
    }
    static String polish(String src,String out,String lang){
        if(out==null)return null;
        out=out.replaceAll("(?<=\\d)：(?=\\d)",":");
        if(!lang.equals("ja"))return out;
        if(src.contains("Xiaomi")||src.contains("シャオミ"))out=out.replaceAll("(?i)Xiaomi","小米");
        if(src.contains("実機"))out=out.replaceAll("实际的?小米(?:设备|机器|手机)|小米的?实际的?(?:设备|机器|手机|机型)|小米的?实机","小米真机")
            .replaceAll("实际的?(?:设备|机器|机型|机(?![会构械制]))|实机","真机");
        if(src.contains("動画"))out=out.replace("样本动画","样片").replace("样品动画","样片");
        if(src.contains("サンプル動画"))out=out.replaceAll("(?:样本|示例|样品|采样|样例|样板)视频","样片");
        if(src.contains("HD")&&(src.contains("動画")||src.contains("映像")))out=out.replaceAll("(?<![a-zA-Z])HD *(?=样片|视频|画面|影像)","高清");
        if(src.contains("音声"))out=out.replace("音声","声音");
        if(src.contains("キーフレーム"))out=out.replaceAll("键盘框|关键影格|关键画格|钥匙框|(?<!关)键帧(?!率)","关键帧");
        if(src.contains("再生速度"))out=out.replace("再生速度","播放速度");
        if(src.contains("滑らか")&&src.matches(".*(?:映像|再生|画面).*"))out=out.replaceAll("(?:恢复到|回到|变回)(?:一个)?(?:平滑|光滑|流畅)的(?:图像|影像|视频|画面)","恢复流畅")
            .replaceAll("(?:视频|影像)会恢复流畅","画面会恢复流畅");
        if(src.contains("テスト")&&TECH.matcher(src).find()&&!src.matches(".*(?:受験|合格点|入学|中間|学校|学生|期末|資格|答案|試験会場).*"))out=out.replace("考试","测试");
        if(src.contains("Android版"))out=out.replace("Android版本","安卓版").replace("Android版","安卓版").replace("安卓版本","安卓版");
        if(src.contains("検証")||src.contains("確認"))out=out.replace("还尚未","尚未");
        return out;
    }
    private static boolean missingNumbers(String s,String t,boolean multi){
        if(s.length()>1200||t.length()>2500)return false;
        Matcher m=NUM.matcher(Normalizer.normalize(s,Normalizer.Form.NFKC));
        Map<String,Integer> required=new HashMap<>();
        while(m.find())if(!multi||m.group().length()>1)required.put(m.group(),required.getOrDefault(m.group(),0)+1);
        if(required.isEmpty())return false;
        m=NUM.matcher(Normalizer.normalize(t,Normalizer.Form.NFKC));
        while(m.find())if(required.containsKey(m.group())){
            int left=required.get(m.group())-1;
            if(left==0)required.remove(m.group());else required.put(m.group(),left);
        }
        return !required.isEmpty();
    }
    static boolean invalid(String src,String out,String lang){
        if(out==null||out.trim().isEmpty()||out.trim().equals(src)||out.length()>Math.max(42,src.length()*3)
                ||!out.matches("(?s).*[一-鿿].*")||out.matches("(?s).*(?:[\\x00-\\x08\\x0b-\\x1f<>�⁇]|[ぁ-ヿ가-힣]{3,}).*")
                ||(src.length()>42&&out.length()<6)||missingNumbers(src,out,true))return true;
        if("ja".equals(lang)){
            if(src.matches(".*(?:まだ.{0,15}(?:ない|ません|おらず)|(?:てい|ており)ません[。！]?$|ていない[。！]?$).*")
                    &&!out.matches(".*(?:没|不|未|无|别|尚待|并非|还需|尚需|从未).*"))return true;
            if(src.contains("キーフレーム")&&!out.contains("关键帧"))return true;
            if(src.contains("とは言って")&&src.contains("ません")&&!out.matches(".*(?:没|未|不).{0,4}(?:说|讲|提|表示|声称).*"))return true;
        }
        return false;
    }
    private static final String[] TERMS={"关键帧","小米","苹果","测试","样片","视频","画面","流畅","性能","安卓","真机","音频","字幕","播放","验证","文件","检查","速度","尚未","原始","如果","恢复","只有","高清"};
    static boolean badBreak(String text,int k){
        char a=text.charAt(k-1),b=text.charAt(k);
        if(Character.isHighSurrogate(a)||Character.isLowSurrogate(b))return true;
        if(a<128&&b<128&&Character.isLetterOrDigit(a)&&Character.isLetterOrDigit(b))return true;
        if((Character.isDigit(a)&&"分秒点时倍年月日%".indexOf(b)>=0)||("分点时".indexOf(a)>=0&&Character.isDigit(b)))return true;
        for(String term:TERMS)for(int i=1;i<term.length();i++)if(text.startsWith(term,k-i))return true;
        return false;
    }
    static List<String> divide(String s,List<Cue> parts){
        if(parts.size()==1)return Collections.singletonList(s);
        if(s.length()<parts.size()*2||s.length()>980)return null;
        double total=0;for(Cue row:parts)total+=Math.max(500,row.b-row.a);
        int start=0;ArrayList<String> out=new ArrayList<>();
        for(int i=0;i+1<parts.size();i++){
            Cue row=parts.get(i);
            double weight=Math.max(500,row.b-row.a);
            double target=start+(s.length()-start)*weight/total;total-=weight;
            double best=Double.MAX_VALUE;int cut=0;
            for(int k=start+(row.text.length()>3?2:1);k<=s.length()-2*(parts.size()-i-1);k++){
                char prev=s.charAt(k-1),next=s.charAt(k);
                if(Character.isHighSurrogate(prev)||Character.isLowSurrogate(next))continue;
                double score=Math.abs(k-target);
                if("，。！？；：、,.!?;".indexOf(prev)>=0)score-=6;
                if("，。！？；：、,.!?;）”".indexOf(next)>=0)score+=24;
                if(badBreak(s,k))score+=35;
                if(s.substring(k).matches("(?s)(?:但是|如果|不过|所以|然而|而且|目前|就能|尚未|仍未|还没|并且|降低|即可|则会|但|却).*"))score-=2;
                if(missingNumbers(row.text,s.substring(start,k),false))score+=12;
                if(missingNumbers(parts.get(i+1).text,s.substring(k),false))score+=10;
                if("和与、的或在把为".indexOf(prev)>=0)score+=2;
                if(score<best){cut=k;best=score;}
            }
            if(cut<=start)return null;
            String piece=s.substring(start,cut).trim();
            if(!piece.matches("(?s).*[\\p{L}\\p{N}].*"))return null;
            out.add(piece);start=cut;
        }
        String last=s.substring(start).trim();
        if(!last.matches("(?s).*[\\p{L}\\p{N}].*"))return null;
        out.add(last);return out;
    }
}
