package org.abueloos.os;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Public building coordinates only. Sorted microdegrees, no location database or network. */
final class ChurchMap {
    private final int[] rows;
    ChurchMap(InputStream stream) throws IOException {
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(stream,32768))) {
            if(in.readInt()!=0x49474c31) throw new IOException("church map format");
            int count=in.readInt();
            if(count<=0 || count>500000) throw new IOException("church map length");
            rows=new int[count*2];
            for(int i=0;i<rows.length;i+=2){
                int y=in.readInt(),x=in.readInt();
                if(y<=27000000 || y>=45000000 || x<=-19000000 || x>=6000000
                        || i>0 && (y<rows[i-2] || (y==rows[i-2] && x<=rows[i-1])))
                    throw new IOException("church map coordinates");
                rows[i]=y; rows[i+1]=x;
            }
            if(in.read()!=-1) throw new IOException("trailing data");
        }
    }

    int size(){return rows.length/2;}

    /** Only nearby buildings matter. WGS84 curvature at the midpoint of each short segment.
     * The search window includes every point within 1 km everywhere in Spain. */
    double nearest(double lat,double lon){
        if(!(lat>=27 && lat<=45 && lon>=-19 && lon<=6))return Double.POSITIVE_INFINITY;
        double y=lat*1e6,x=lon*1e6;
        int left=0,right=size();
        while(left<right){
            int mid=(left+right)>>>1;
            if(rows[mid*2]<y-10000)left=mid+1; else right=mid;
        }
        double best=Double.POSITIVE_INFINITY;
        final double scale=Math.PI*6378137.0/180000000.0,e2=0.0066943799901413165;
        for(int i=left*2;i<rows.length && rows[i]<=y+10000;i+=2){
            double dx=rows[i+1]-x;
            if(Math.abs(dx)>14000)continue;
            double mid=Math.toRadians((rows[i]+y)/2000000.0);
            double s=Math.sin(mid),q=1-e2*s*s;
            double unit=scale/Math.sqrt(q);
            double east=dx*unit*Math.cos(mid),north=(rows[i]-y)*unit*(1-e2)/q;
            best=Math.min(best,east*east+north*north);
        }
        return Math.sqrt(best);
    }
}
