package cn.tingyi.player;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static cn.tingyi.player.Captions.*;

final class Library {
    final Context app;
    final ContentResolver cr;
    final SharedPreferences prefs;
    final File folder;
    Library(Context c){
        app=c.getApplicationContext();cr=app.getContentResolver();
        prefs=app.getSharedPreferences("tingyi",Context.MODE_PRIVATE);
        folder=new File(app.getFilesDir(),"subtitles");folder.mkdirs();
    }
    static final class Movie {
        final String name,id,subfolder;
        final Uri uri,parent;final long size,modified;
        Uri side;
        String sideName;
        boolean ambiguous,demo;
        Movie(Uri uri,Uri parent,String dir,String name,long size,long mtime){
            this.uri=uri;this.parent=parent;this.name=name;this.size=size;this.modified=mtime;subfolder=dir;
            String key;
            try{key=uri.getAuthority()+"/"+DocumentsContract.getDocumentId(uri);}
            catch(Exception e){key=uri.toString();}
            id=hash(key+"#"+size);
        }
        String title(){return stem(name);}
        String sideTitle(){return title()+".srt";}
    }
    static class Selection {
        ArrayList<Movie> items=new ArrayList<>();String title="临时列表";Uri tree;
        int skipped;boolean warning;
    }
    static final class Loaded {
        ArrayList<Cue> cues=new ArrayList<>();String source="",note="";
        boolean has(){return !cues.isEmpty();}
    }
    static String hash(String s){
        try{
            byte[] d=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder k=new StringBuilder();
            for(int i=0;i<16;i++){k.append(Character.forDigit((d[i]>>4)&15,16)).append(Character.forDigit(d[i]&15,16));}
            return k.toString();
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    String nameOf(Uri u){
        try(Cursor c=cr.query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))return c.getString(0);
        }catch(Exception ignored){}
        String tail=u.getLastPathSegment();return tail==null?"视频":tail.substring(tail.lastIndexOf('/')+1);
    }
    Movie one(Uri file) throws IOException{
        if(file==null||!"content".equals(file.getScheme()))throw new IOException("请选择手机文件管理器中的视频");
        String name=null;long length=-1;
        try(Cursor c=cr.query(file,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(c!=null&&c.moveToFirst()){
                int idx=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(idx>=0)name=c.getString(idx);
                idx=c.getColumnIndex(OpenableColumns.SIZE);if(idx>=0&&!c.isNull(idx))length=c.getLong(idx);
            }
        }catch(Exception ignored){}
        if(name==null||name.trim().isEmpty())name=nameOf(file);
        return new Movie(file,null,"",name,length,0);
    }
    Movie sample() throws IOException{
        File file=asset("morning.mp4",app.getFilesDir());
        Movie m=new Movie(Uri.fromFile(file),null,"","清晨列车.mp4",file.length(),0);m.demo=true;return m;
    }
    synchronized File asset(String name,File parent) throws IOException{
        File f=new File(parent,name);
        if(f.isFile()&&f.length()>0)return f;
        AtomicFile af=new AtomicFile(f);FileOutputStream out=af.startWrite();
        try(InputStream in=app.getAssets().open(name)){
            byte[] buf=new byte[65536];int n;
            while((n=in.read(buf))>0)out.write(buf,0,n);
            af.finishWrite(out);return f;
        }catch(IOException ex){af.failWrite(out);throw ex;}
    }
    static String address(Uri u){return u==null?"":u.toString();}
    void rememberPermission(Uri uri,int flags) {
        if(uri==null||!"content".equals(uri.getScheme()))return;
        int mask=flags&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if(mask==0)return;
        try{cr.takePersistableUriPermission(uri,mask);}catch(Exception ignored){
            try{cr.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception noAccess){}
        }
    }
    private static final String[] FIELDS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
    private static final class Dir {
        final String doc,relative;
        Dir(String doc,String relative){this.doc=doc;this.relative=relative;}
    }
    Selection scan(Uri tree,boolean recursive) throws IOException{
        Selection result=new Selection();result.tree=tree;
        String start=DocumentsContract.getTreeDocumentId(tree);
        result.title=nameOf(DocumentsContract.buildDocumentUriUsingTree(tree,start));
        HashSet<String> known=new HashSet<>();
        ArrayDeque<Dir> dirs=new ArrayDeque<>();dirs.add(new Dir(start,""));
        while(!dirs.isEmpty()&&!Thread.currentThread().isInterrupted()){
            Dir d=dirs.removeFirst();if(!known.add(d.doc))continue;
            if(known.size()>5000||result.items.size()>=18000){result.warning=true;break;}
            Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,d.doc);
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,d.doc);
            List<Movie> videos=new ArrayList<>(),subtitles=new ArrayList<>();
            try(Cursor c=cr.query(children,FIELDS,null,null,null)){
                if(c==null)throw new IOException("无法读取文件夹");
                while(c.moveToNext()){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    String id=c.getString(0),name=c.getString(1),mime=c.getString(2);
                    if(id==null||name==null||name.startsWith("."))continue;
                    if(Document.MIME_TYPE_DIR.equals(mime)){
                        if(recursive)dirs.add(new Dir(id,d.relative+name+"/"));continue;
                    }
                    if(!media(name)&&!sub(name))continue;
                    long size=c.isNull(3)?-1:c.getLong(3),mod=c.isNull(4)?0:c.getLong(4);
                    if(size==0){if(media(name))result.skipped++;continue;}
                    Movie m=new Movie(DocumentsContract.buildDocumentUriUsingTree(tree,id),parent,d.relative,name,size,mod);
                    if(sub(name))subtitles.add(m);else videos.add(m);
                }
            }catch(Exception ex){
                if(d.doc.equals(start))throw new IOException("文件夹访问权限已失效，请重新选择");
                result.warning=true;continue;
            }
            attach(videos,subtitles);result.items.addAll(videos);
        }
        sort(result.items,prefs.getInt("sort",0));
        return result;
    }
    void sort(ArrayList<Movie> rows,int by){
        rows.sort((a,b)->{
            if(by==2&&a.modified!=b.modified)return Long.compare(b.modified,a.modified);
            int n=compare(a.subfolder,b.subfolder);if(n==0)n=compare(a.name,b.name);
            return by==1?-n:n;
        });
    }
    private static String keyName(String s){return s.toLowerCase(Locale.ROOT);}
    static void attach(List<Movie> videos,List<Movie> subs){
        HashMap<String,Integer> occurrences=new HashMap<>();
        HashMap<String,List<Movie>> map=new HashMap<>();
        for(Movie v:videos){String key=keyName(v.title());occurrences.put(key,occurrences.getOrDefault(key,0)+1);}
        for(Movie s:subs){
            String key=keyName(s.title());for(int k=0;k<3;k++){
                map.computeIfAbsent(key,z->new ArrayList<>()).add(s);
                int dot=key.lastIndexOf('.');if(dot<0)break;key=key.substring(0,dot);
            }
        }
        for(Movie v:videos){
            String key=keyName(v.title());v.ambiguous=occurrences.get(key)>1;
            if(v.ambiguous)continue;
            List<Movie> candidates=map.get(key);if(candidates==null)continue;
            int best=Integer.MAX_VALUE;
            for(Movie c:candidates){
                int score=match(v.name,c.name);
                if(score<best){v.side=c.uri;v.sideName=c.name;best=score;}
            }
        }
    }
    Selection collect(List<Uri> list) throws IOException{
        Selection r=new Selection();List<Movie> subs=new ArrayList<>();
        HashSet<String> used=new HashSet<>();
        for(Uri u:list){
            if(u==null||!used.add(u.toString()))continue;
            try{
                Movie m=one(u);
                if(m.size==0){r.skipped++; continue;}
                if(sub(m.name)){subs.add(m);continue;}
                String t=cr.getType(u);
                if(media(m.name)||(t!=null&&t.startsWith("video/")))r.items.add(m);else r.skipped++;
            }catch(Exception ex){r.skipped++;}
        }
        attach(r.items,subs);
        if(r.items.size()==1&&subs.size()==1){Movie m=r.items.get(0);m.side=subs.get(0).uri;m.sideName=subs.get(0).name;}
        sort(r.items,prefs.getInt("sort",0));return r;
    }
    File local(Movie m){return new File(folder,m.id+".srt");}
    File prior(Movie m){return new File(folder,m.id+".previous.srt");}
    String positionKey(Movie m){return "point."+m.id;}
    boolean hasLocal(Movie m){return local(m).length()>0;}
    boolean available(Movie m){return hasLocal(m)||m.side!=null||prefs.contains("link."+m.id);}
    static byte[] full(InputStream is)throws IOException{ return Captions.read(is); }
    ArrayList<Cue> external(Uri u) throws IOException{
        try{
            ArrayList<Cue> rows=parse(full(cr.openInputStream(u)));
            if(rows.isEmpty())throw new IOException("没有读到时间轴，请选 SRT、VTT、ASS 或 SSA 文件");
            return rows;
        }catch(SecurityException e){throw new IOException("字幕权限已失效，请重新选择字幕");}
    }
    Loaded load(Movie m){
        Loaded result=new Loaded();
        String ref=prefs.getString("link."+m.id,"");
        if(!ref.isEmpty())try{
            result.cues=external(Uri.parse(ref));result.source="手动字幕";return result;
        }catch(Exception ex){result.note="上次选的字幕已无法读取";}
        if(hasLocal(m))try{
            result.cues=parse(new AtomicFile(local(m)).readFully());
            if(!result.cues.isEmpty()){result.source="本机字幕";return result;}
        }catch(Exception ex){result.note="本机字幕无法读取";}
        if(m.side!=null)try{
            result.cues=external(m.side);result.source="同名字幕";
        }catch(Exception ex){result.note="同名字幕无法读取";}
        return result;
    }
    private static void write(File destination,byte[] bytes) throws IOException{
        AtomicFile f=new AtomicFile(destination);FileOutputStream os=f.startWrite();
        try{
            os.write(bytes);os.flush();f.finishWrite(os);
        }catch(Exception ex){f.failWrite(os);throw new IOException("请检查手机剩余空间");}
        if(!Arrays.equals(bytes,f.readFully()))throw new IOException("字幕保存后校验失败");
    }
    static final Object LOCK=new Object();
    String save(Movie m,List<Cue> cues,boolean export) throws IOException{
        if(cues.isEmpty())throw new IOException("没有可以保存的字幕");
        byte[] bytes=srt(cues);
        if(bytes.length>LIMIT||parse(bytes).size()!=cues.size())throw new IOException("字幕格式校验未通过");
        synchronized(LOCK){
            File f=local(m);
            if(f.isFile()){
                byte[] old=new AtomicFile(f).readFully();
                if(!Arrays.equals(bytes,old)&&!parse(old).isEmpty())write(prior(m),old);
            }
            write(f,bytes);
            prefs.edit().remove("link."+m.id).putInt("n."+m.id,cues.size()).apply();
            if(!export||m.parent==null||m.ambiguous)return "已保存在播放器内";
            if(!prefs.getBoolean("sibling",true))return "已保存在播放器内";
            try{
                if(m.side!=null&&m.sideName!=null&&m.sideName.equalsIgnoreCase(m.sideTitle()))return "本机字幕已更新，原同名文件保留";
                String pid=DocumentsContract.getDocumentId(m.parent);
                Uri search=DocumentsContract.buildChildDocumentsUriUsingTree(m.parent,pid);
                try(Cursor c=cr.query(search,new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
                    if(c==null)return "已保存在播放器内";
                    while(c.moveToNext())if(m.sideTitle().equalsIgnoreCase(c.getString(0)))return "原同名文件保留，可另行导出";
                }
                Uri newFile=DocumentsContract.createDocument(cr,m.parent,"application/x-subrip",m.sideTitle());
                if(newFile==null)return "已保存在播放器内，可手动导出";
                try{export(newFile,bytes);}catch(Exception e){
                    // Only remove the empty document just created by this call.
                    try{
                        if(one(newFile).size==0)DocumentsContract.deleteDocument(cr,newFile);
                    }catch(Exception ignored){}
                    return "已保存在播放器内，请手动导出";
                }
                return "已保存到视频旁边";
            }catch(Exception ex){return "已保存在播放器内，可手动导出";}
        }
    }
    void restore(Movie m) throws IOException{
        synchronized(LOCK){
            if(!prior(m).isFile())throw new IOException("没有备份");
            ArrayList<Cue> list=parse(new AtomicFile(prior(m)).readFully());
            save(m,list,false);
        }
    }
    void export(Uri destination,byte[] body)throws IOException{
        // Reject media before requesting a truncating file descriptor, even
        // if a picker accidentally returns an input document on export.
        String mime;
        try{mime=cr.getType(destination);}catch(RuntimeException e){throw new IOException("无法确认文件类型",e);}
        if(media(nameOf(destination))||(mime!=null&&mime.toLowerCase(Locale.ROOT).startsWith("video/")))
            throw new IOException("请选择新的字幕文件或图片，不能覆盖视频");
        try(OutputStream os=cr.openOutputStream(destination,"wt")){
            if(os==null)throw new IOException("无法写入这个位置");
            os.write(body);os.flush();
        }catch(SecurityException e){throw new IOException("没有写入权限");}
    }
}
