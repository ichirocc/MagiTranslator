package nie.translator.rtranslator.voice_translation.neural_networks.voice;
import ai.onnxruntime.*;
import java.io.*; import java.nio.*; import java.nio.file.*; import java.util.*;
/** Recorder's automatic mode replayed on a file, with the app's NoiseGate, HighPass, Voicing and the Silero v4 model. Time = samples read. */
public class Sim {
  static OrtEnvironment env; static OrtSession sess;
  static class Vad { float[][][] h=new float[2][1][64], c=new float[2][1][64]; int sp=0, si=0; final int maxSi=300/32, maxSp=50/32;
    boolean isSpeech(short[] a) throws Exception { float[][] in=new float[1][512]; for(int i=0;i<512;i++) in[0][i]=a[i]/32767f;
      Map<String,OnnxTensor> m=new HashMap<>(); m.put("input",OnnxTensor.createTensor(env,in)); m.put("sr",OnnxTensor.createTensor(env,new long[]{16000}));
      m.put("h",OnnxTensor.createTensor(env,h)); m.put("c",OnnxTensor.createTensor(env,c)); float p;
      try(OrtSession.Result r=sess.run(m)){ p=((float[][])r.get(0).getValue())[0][0]; h=(float[][][])r.get(1).getValue(); c=(float[][][])r.get(2).getValue(); }
      for(OnnxTensor t:m.values()) t.close();
      if(p>0.5f){ if(sp<=maxSp) sp++; if(sp>maxSp){ si=0; return true; } }
      else { if(si<=maxSi) si++; if(si>maxSi){ sp=0; return false; } else if(sp>maxSp) return true; }
      return false; } }
  static class V { String name; int prev, timeout, read, sens; boolean steady; }
  static int waitFor(V v,long ms){ return v.steady?AutoCut.waitMillis(ms,v.timeout):v.timeout; }
  public static void main(String[] a) throws Exception {
    env=OrtEnvironment.getEnvironment(); OrtSession.SessionOptions o=new OrtSession.SessionOptions(); o.setIntraOpNumThreads(1); sess=env.createSession(a[0],o);
    // variant: name:prev:timeout:read:steady(0/1):sensitivity
    List<V> vs=new ArrayList<>(); for(String s:a[1].split(",")){ String[] p=s.split(":"); V v=new V(); v.name=p[0]; v.prev=Integer.parseInt(p[1]); v.timeout=Integer.parseInt(p[2]); v.read=Integer.parseInt(p[3]); v.steady=p[4].equals("1"); v.sens=Integer.parseInt(p[5]); vs.add(v);} 
    File[] fs=new File(a[2]).listFiles((d,n)->n.endsWith(".raw")&&n.startsWith(a[3])); Arrays.sort(fs);
    List<String> out=Collections.synchronizedList(new ArrayList<>());
    List<Object[]> jobs=new ArrayList<>(); for(File f:fs) for(V v:vs) jobs.add(new Object[]{f,v});
    jobs.parallelStream().forEach(j->{ try{ run((File)j[0],(V)j[1],out);}catch(Exception e){throw new RuntimeException(e);} });
    try(PrintWriter w=new PrintWriter(a[4])){ for(String s:out) w.println(s);} }
  static void run(File f,V v,List<String> out) throws Exception {
    byte[] b=Files.readAllBytes(f.toPath()); short[] x=new short[b.length/2]; ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(x);
    HighPass hp=new HighPass(16000); for(int i=0;i<x.length;i++) x[i]=(short)Math.max(-32768,Math.min(32767,Math.round(hp.process(x[i]/32768f)*32768)));
    NoiseGate g=new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO); Vad vad=new Vad(); String scene=f.getName().replace(".raw","");
    float pct=1f-v.sens/100f; int user= pct<0.5f? Math.round(400+1100*(pct*2)) : Math.round(1500+13500*((pct-0.5f)*2));
    int prevEnd=0; boolean early=false; int last=-1, start=0, first=0, sr=0, vr=0; double mv=0; boolean cnt=false; int runStart=-1;
    for(int e=v.read;e<=x.length;e+=v.read){ int s=e-v.read; int loud=0; int thr=Math.min(user,Math.max(250,(int)Math.round(g.background()*3)));
      for(int i=s;i<e;i++) if(Math.abs(x[i])>thr) loud++;
      boolean voice=false; for(int i=s;i<e;i+=512) if(vad.isSpeech(Arrays.copyOfRange(x,i,i+512))){voice=true;break;}
      double lev=NoiseGate.rms(x,s,e); boolean near=g.isNear(lev); g.observe(lev);
      boolean ns=loud>=15&&voice&&near; boolean conf=g.startConfirmed(ns);
      if(ns){ if(runStart<0) runStart=s; if(last<0&&!cnt){sr=0;vr=0;mv=0;cnt=true;} sr++; double p=Voicing.periodicity(x,s,e,16000); if(p>=Voicing.VOICED)vr++; mv=Math.max(mv,p);} else { runStart=-1; if(last<0&&!conf) cnt=false; }
      boolean hear= last<0?conf:ns; int end=0;
      if(hear){ if(last<0){ if(v.steady) start=Math.max(0,e-AutoCut.startSamples(v.prev*16,e-runStart,prevEnd==0?Long.MAX_VALUE:e-prevEnd,early,16000)); else start=Math.max(0,e-v.prev*16); }
        last=e; long held=(e-start)/16; if(held>29000) end=e; }
      else if(last>=0 && (e-last)/16>waitFor(v,(e-start)/16)) end=e;
      if(end>0){ out.add(v.name+"\t"+scene+"\t"+start+"\t"+end+"\t"+sr+"\t"+vr+"\t"+String.format(Locale.ROOT,"%.3f",mv)+"\t"+last+"\t"+(v.steady&&AutoCut.noVoice((long)sr*v.read,vr,16000)?1:0)); early=v.steady && last!=e && (e-last)/16<=v.timeout; prevEnd=end; last=-1; cnt=false; }
    } }
}
