package cn.tingyi.player;

import java.util.*;
import java.util.concurrent.*;
import java.io.*;

/** Deterministic host checks, no device or media access. */
public final class UpgradeCheck {
    static void need(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static void seek(){
        SeekWindow w=new SeekWindow();
        need(w.speed(3f)==3f,"idle");
        w.start(299000,81);
        need(w.speed(3f)==1f&&w.speed(.5f)==.5f,"requested rates");
        need(!w.poll(10,299000,true,true,81),"command return");
        need(!w.poll(350,299400,true,true,81),"audio-only progress insufficient");
        need(!w.poll(475,299600,true,true,82),"single frame insufficient");
        need(w.poll(580,299700,true,true,84)&&w.speed(3f)==3f,"new frames and clock");
        w.start(3201000,417);w.poll(0,3201000,true,true,417);
        need(w.stalled(1600,417,4498000)<0,"do not switch a warming decoder");
        need(w.stalled(1820,417,4498000)==3201000,"frozen counter despite moving clock");
        need(w.stalled(1850,419,4498000)<0,"recovering on its own");
        need(w.stalled(1850,-1,4498000)<0,"missing counter");
        need(w.stalled(1850,417,3202100)<0,"near end");
        w.paused();
        need(w.stalled(30000,417,4498000)<0,"paused is not a stall");
        w.start(399000,89);
        need(!w.poll(700,399000,true,true,89),"immediate target");
        need(!w.poll(880,3202000,true,true,121),"stale clock");
        need(w.retry(980,3202000,125)<0,"no early reseek");
        need(w.retry(1760,3202100,126)==399000,"recover dropped request");
        need(!w.poll(1800,399100,true,false,126),"no output");
        need(w.retry(3300,3202100,126)<0,"one recovery");
        need(w.poll(4000,3203000,true,false,126)&&w.speed(2f)==2f,"bounded fallback");
        w.start(349000,120);w.poll(4050,349000,true,true,122);
        w.start(299000,125);
        need(!w.poll(4700,349300,true,true,130)&&w.useTarget(349300),"newest seek");
        w.paused();
        need(!w.poll(47000,299090,true,true,131),"paused interval excluded");
        need(w.poll(47400,299510,true,true,133)&&w.speed(1.5f)==1.5f,"preserve changed speed");
        w.start(0,-1);w.poll(50000,0,true,true,-1);
        need(!w.poll(50350,310,true,true,-1),"preroll without stats");
        need(w.poll(50700,660,true,true,-1),"bounded no counters");
        w.start(600,0);w.reset();need(!w.active()&&w.speed(3f)==3f,"switch file");
    }
    static void policy(){
        need(WorkBudget.slots(0,8,5800,1800,false,false,false)==2,"automatic");
        need(WorkBudget.slots(1,8,12000,8900,false,false,false)==1,"manual serial");
        need(WorkBudget.slots(2,8,12000,190,false,false,false)==1,"memory pressure");
        need(WorkBudget.slots(2,8,12000,2600,true,false,false)==1,"thermal or battery pressure");
        need(WorkBudget.slots(0,8,3400,1560,false,false,true)==1,"large model");
        need(WorkBudget.slots(2,1,1900,620,false,true,false)==2,"light models");
        need(WorkBudget.slots(0,1,1900,620,false,true,false)==1,"small device");
        for(int cpu=1;cpu<40;cpu++)for(int jobs=1;jobs<=2;jobs++){
            int count=WorkBudget.threads(cpu,jobs);
            need(count>=1&&count<=4,"bounded worker size");
            need(cpu<=jobs||count*jobs<cpu,"leave a core");
        }
    }
    static void pipe()throws Exception{
        final CountDownLatch started=new CountDownLatch(1),more=new CountDownLatch(1);
        final List<Long> times=new CopyOnWriteArrayList<>();
        AudioStream.Sink s=new AudioStream.Sink(){
            public void check(){}
            public void window(float[] data,long time,long len)throws Exception{
                times.add(time);
                if(time==0){started.countDown();need(more.await(4,TimeUnit.SECONDS),"no overlap");}
                if(time==123456)throw new IOException("expected");
            }
        };
        float[] samples=new float[16000*55];
        try(SpeechPipe p=new SpeechPipe(s,true)){
            p.window(samples,0,116000);
            need(started.await(4,TimeUnit.SECONDS),"first block");
            more.countDown();p.window(samples,55000,116000);
            p.window(new float[16000*6],110000,116000);
        }
        need(times.equals(Arrays.asList(0L,55000L,110000L)),"order or missing tail");
        boolean error=false;
        try(SpeechPipe p=new SpeechPipe(s,true)){
            p.window(samples,123456,233000);
        }catch(IOException ex){error="expected".equals(ex.getMessage());}
        need(error,"lost worker error");
        try(SpeechPipe p=new SpeechPipe(s,false)){p.window(samples,77,500000);}
        need(times.get(times.size()-1)==77,"direct path");
    }
    static void pace(){
        SeekWindow.Pace p=new SeekWindow.Pace();
        need(!p.sample(0,1000,20,10,0,24),"start");
        need(!p.sample(1700,6100,143,133,0,24),"healthy");
        need(!p.sample(3400,11200,266,256,0,24),"do not drop smooth frames");
        need(!p.sample(5100,16300,294,281,9,24),"one slow sample");
        need(!p.sample(6800,21400,416,393,10,24),"recovered");
        need(!p.sample(8500,26500,448,418,22,24),"first slow sample");
        need(p.sample(10200,31600,478,444,33,24),"persistent lag");
        p.reset();
        need(!p.sample(0,0,0,0,0,24),"unavailable start");
        need(!p.sample(1700,5000,0,0,0,24),"missing counters");
        need(!p.sample(3400,10000,0,0,0,24),"unsupported statistics");
        need(!p.sample(5200,15200,130,0,25,24),"stalled output");
        need(p.sample(6900,20300,261,1,55,24),"clock without rendered picture");
        need(!p.sample(8700,800000,265,2,72,24),"discontinuous time");
        need(!p.sample(10500,805000,276,5,77,24),"first window after jump");
        p.reset();
        need(!p.sample(12500,810000,290,6,88,24),"pause clears streak");
        need(!p.sample(14500,816000,294,8,96,8),"no low-fps adaptation");
        need(!p.sample(16500,822000,300,8,115,8),"still low fps");
    }
    public static void main(String[] args)throws Exception{
        seek();pace();policy();pipe();System.out.println("PASS seek, sustained playback, queue budgets, ordered audio, errors");
    }
}
