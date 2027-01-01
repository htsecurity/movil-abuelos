package org.abueloos.os;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Random;

final class ChurchSelfTest {
    private static int checked;
    private static void ok(boolean b) {
        checked++;
        if(!b) throw new AssertionError("fallo " + checked);
    }
    private static ChurchMap map(int... coords) throws IOException {
        ByteBuffer b=ByteBuffer.allocate(8+coords.length*4);
        b.putInt(0x49474c31).putInt(coords.length/2);
        for(int i:coords)b.putInt(i);
        return new ChurchMap(new ByteArrayInputStream(b.array()));
    }
    private static void bad(int... coords) {
        try {map(coords);throw new AssertionError("invalid input accepted");}
        catch(IOException expected){checked++;}
    }
    public static void main(String[] args) throws IOException {
        bad();bad(-1,500000);bad(40000000,-3000000,39999999,-3000000);
        bad(40000000,8000000);bad(40000000,1000000,40000000,1000000);
        try {new ChurchMap(new ByteArrayInputStream(new byte[8])); throw new AssertionError();}
        catch(IOException expected){checked++;}
        ChurchMap m=map(28000000,-16000000,40000000,-3000000,40000000,-2995000,43000000,0000000);
        ok(m.nearest(40,-3)==0);ok(m.nearest(28,-16)==0);ok(m.nearest(43,0)==0);
        ok(m.nearest(40.0027018,-3)<300);ok(m.nearest(40.0027020,-3)>300);
        ok(m.nearest(40,-2.9975)<300);ok(m.nearest(40,-2.992)>200);ok(m.nearest(40,-2.991)>300);
        ok(m.nearest(34,0)>300);ok(m.nearest(0,0)>300);
        // A live Android 11 GPS provider may put Unix time in the monotonic field.
        long boot=1_000_000L, wall=1_800_000_000_000L;
        ok(ChurchVisit.sampleTime(boot,wall,boot-20,0)==boot-20);
        ok(ChurchVisit.sampleTime(boot,wall,wall-20,wall-20)==boot-20);
        ok(ChurchVisit.sampleTime(boot,wall,boot+20,wall)==0);
        ok(ChurchVisit.sampleTime(boot,wall,wall-20000,wall-20000)==0);
        ok(ChurchVisit.sampleTime(boot,wall,wall+3000,wall+3000)==0);
        ok(ChurchVisit.sampleTime(boot,wall,wall,wall-50000)==0);
        ok(ChurchVisit.sampleTime(boot,wall,0,wall)==0);
        ok(ChurchVisit.sampleTime(boot,wall,Long.MAX_VALUE,wall)==0);
        ok(ChurchVisit.sampleTime(boot,wall,wall,Long.MIN_VALUE)==0);
        ChurchVisit v=new ChurchVisit();
        long t=1_000_000;
        ok(!v.update(t,t,80,40));ok(!v.update(t,t-130000,4,50));
        ok(!v.update(t,t,5,300.001)); t+=1000;
        ok(v.update(t,t,5,300)); t+=1000;
        ok(v.update(t,t,4,301));ok(v.update(t+10000,t,4,301)); t+=12000;
        ok(!v.update(t,t,4,301)); t+=1000;
        ok(v.update(t,t,5,299));t+=1000;
        ok(v.update(t,t,60,1500)); t+=2000;
        ok(v.update(t,t-3000,6,1500)); t+=2000;
        ok(v.update(t,t,4,302)); t+=8000;
        ok(v.update(t,t,4,290)); t+=4000;
        ok(v.update(t,t,4,301)); t+=5000;
        ok(!v.update(t,t,5,320)); t+=1000;
        ok(v.update(t,t,10,290)); t+=1000;
        ok(v.update(t,0,0,Double.NaN));
        ok(!v.update(t+ChurchVisit.HOLD_MS,0,0,Double.NaN));
        ok(!v.update(t+1,t+300,3,200));
        v=new ChurchVisit();
        for(int i=-1000;i<=6000;i+=20){
            t+=5000;ok(v.update(t,t,5,m.nearest(40,-3+i/1000000.0)));
        }
        ok(!v.update(t+10000,t+10000,5,m.nearest(40,-2.991)));
        if(args.length>0){
            ChurchMap osm=new ChurchMap(new FileInputStream(args[0]+"/osm.bin"));
            ChurchMap ign=new ChurchMap(new FileInputStream(args[0]+"/ign.bin"));
            ok(osm.size()>=20000);ok(ign.size()>=7000);
            double[][] examples={{40.4156,-3.7145},{41.4036,2.1744},{42.8806,-8.5446},{37.3861,-5.9935},
              {39.5674,2.6483},{28.1006,-15.4150},{35.8886,-5.3169},{35.2941,-2.9330}};
            for(double[] p:examples) {
                double d=Math.min(osm.nearest(p[0],p[1]),ign.nearest(p[0],p[1]));
                if(d>300)throw new AssertionError(java.util.Arrays.toString(p)+" "+d);
                checked++;
            }
            Random rnd=new Random(42);long start=System.nanoTime();
            for(int i=0;i<10000;i++){ double lat=36+rnd.nextDouble()*7,lon=-8+rnd.nextDouble()*11;
                ok(Math.min(osm.nearest(lat,lon),ign.nearest(lat,lon))>=0);}
            System.out.println("10 000 búsquedas en ambos mapas: "+(System.nanoTime()-start)/1000000+" ms");
        }
        System.out.println("Iglesias OK, "+checked+" comprobaciones");
    }
}
