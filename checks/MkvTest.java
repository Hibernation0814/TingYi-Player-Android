package cn.tingyi.player;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import static cn.tingyi.player.Captions.*;
public final class MkvTest {
    static void require(boolean pass,String name){if(!pass)throw new AssertionError(name);}
    static ArrayList<Cue> read(Path path,boolean cn,String lang)throws Exception{
        try(FileChannel file=FileChannel.open(path)){return MkvText.read(file,cn,lang,()->{});}
    }
    public static void main(String[] args)throws Exception{
        Path assets=Paths.get(args[0]);
        ArrayList<Cue> expected=parse(Files.readAllBytes(assets.resolve("test-play.srt")));
        List<Path> samples=new ArrayList<>();samples.add(assets.resolve("test-embedded.mkv"));
        for(int i=1;i<args.length;i++)samples.add(Paths.get(args[i]));
        for(Path f:samples){
            for(boolean cn:new boolean[]{false,true}){
                ArrayList<Cue> actual=read(f,cn,"auto");
                require(actual.size()==expected.size(),"Wrong cue count "+f+" got "+actual.size());
                for(int i=0;i<actual.size();i++){
                    Cue c=actual.get(i),e=expected.get(i);
                    require(Math.abs(c.a-e.a)<=1&&Math.abs(c.b-e.b)<=1&&c.text.equals(e.text)&&chinese(c.lang),"Mismatched cue "+i+" "+c.a+".."+c.b+" "+c.text);
                }
                require(active(actual,2100)==1&&active(actual,3400)<0,"seek");
            }
            System.out.println("PASS "+f.getFileName()+" extracted exact subtitle times and text");
        }
        require(read(assets.resolve("test-play.mp4"),false,"auto").isEmpty(),"A non-MKV file");
        try(FileChannel f=FileChannel.open(samples.get(0))){
            final int[] calls={0};boolean stopped=false;
            try{MkvText.read(f,true,"auto",()->{if(++calls[0]==3)throw new InterruptedException();});}
            catch(InterruptedException ex){stopped=true;}
            require(stopped,"Cancellation");
        }
        Path tmp=Files.createTempFile("mkv-test",".bin");
        try{
            byte[] valid=Files.readAllBytes(samples.get(0));
            for(int n:new int[]{0,3,8,24,59,200,3100,8191,65536}){
                Files.write(tmp,Arrays.copyOf(valid,n));
                try{require(read(tmp,true,"auto").isEmpty(),"truncated file");}
                catch(IOException invalid){}
            }
        }finally{Files.deleteIfExists(tmp);}
        System.out.println("PASS unsupported format, truncated inputs and cancellation");
    }
}
