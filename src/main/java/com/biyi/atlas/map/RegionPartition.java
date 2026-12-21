package com.biyi.atlas.map;

import java.awt.geom.*;
import java.util.*;

/** Shared edges are legal. Crossing polygons or an identical footprint are not. */
public final class RegionPartition {
    private RegionPartition(){}
    private static Area area(List<double[]> ring){
        Path2D.Double path=new Path2D.Double();
        if(ring.size()>=3){
            path.moveTo(ring.get(0)[0],ring.get(0)[1]);
            for(int i=1;i<ring.size();i++)path.lineTo(ring.get(i)[0],ring.get(i)[1]);
            path.closePath();
        }
        return new Area(path);
    }
    public static boolean overlap(List<double[]> a,List<double[]> b){
        Area test=area(a);test.intersect(area(b));return meaningful(test);
    }
    // Ignore rounding slivers at intersections with oblique edges. Use local coordinates for area.
    private static boolean meaningful(Area area){
        if(area.isEmpty())return false;
        var it=area.getPathIterator(null);
        double[] p=new double[6];
        double x=0,z=0,u=0,v=0,sum=0;
        for(;!it.isDone();it.next()){
            int kind=it.currentSegment(p);
            if(kind==PathIterator.SEG_MOVETO){x=p[0];z=p[1];u=v=sum=0;}
            if(kind==PathIterator.SEG_LINETO){
                sum+=u*(p[1]-z)-v*(p[0]-x);u=p[0]-x;v=p[1]-z;
            }
            if(kind==PathIterator.SEG_CLOSE&&Math.abs(sum)>1e-7)return true;
        }
        return false;
    }
    public static boolean encloses(List<double[]> outer,List<double[]> child){
        Area a=area(child);
        if(!meaningful(a))return false;
        a.subtract(area(outer));
        return !meaningful(a);
    }

    /** Clip segments too, including a chord whose endpoints both lie inside a concave parent. */
    public static List<double[]> fit(List<double[]> outer,List<double[]> child){
        if(encloses(outer,child))return child;
        Area part=area(child);
        part.intersect(area(outer));
        if(!meaningful(part))throw new IllegalArgumentException("贴合后区域会消失，请调整边界");
        List<double[]> ring=new ArrayList<>(), result=null;
        double[] p=new double[6];
        for(var it=part.getPathIterator(null);!it.isDone();it.next()){
            switch(it.currentSegment(p)){
                case PathIterator.SEG_MOVETO -> {ring=new ArrayList<>();ring.add(new double[]{p[0],p[1]});}
                case PathIterator.SEG_LINETO -> {
                    if(!near(ring.get(ring.size()-1),p))ring.add(new double[]{p[0],p[1]});
                }
                case PathIterator.SEG_CLOSE -> {
                    if(near(ring.get(0),ring.get(ring.size()-1)))ring.remove(ring.size()-1);
                    if(!meaningful(area(ring)))continue;
                    if(result!=null)throw new IllegalArgumentException("贴合后区域会分裂或出现孔洞，请先调整顶点");
                    result=ring;
                }
            }
        }
        if(result==null||!encloses(outer,result))throw new IllegalArgumentException("无法安全贴合，请调整顶点");
        return result;
    }
    private static boolean near(double[] a,double[] b){
        return Math.abs(a[0]-b[0])<1e-8&&Math.abs(a[1]-b[1])<1e-8;
    }

    public static AtlasRegion fitted(AtlasRegion parent,AtlasRegion child){
        List<double[]> ring=fit(parent.outline(),child.outline());
        if(ring==child.outline())return child;
        if(MapPolygon.contains(ring,child.labelX(),child.labelZ()))
            return child.withOutline(ring,child.labelX(),child.labelZ());
        // Choose a point on an interior scanline when clipping displaced the label.
        var box=area(ring).getBounds2D();
        double z=box.getCenterY();
        var xs=new ArrayList<Double>();
        double[] a=ring.get(ring.size()-1);
        for(var b:ring){
            if((a[1]>z)!=(b[1]>z))xs.add(a[0]+(b[0]-a[0])*(z-a[1])/(b[1]-a[1]));
            a=b;
        }
        Collections.sort(xs);
        double x=box.getCenterX(),span=0;
        for(int i=1;i<xs.size();i+=2){
            double d=xs.get(i)-xs.get(i-1);
            if(d>span){span=d;x=xs.get(i-1)+d/2;}
        }
        return child.withOutline(ring,x,z);
    }

    public static double[] snap(List<AtlasRegion> regions,String excluded,double x,double z,double radius){
        double best=radius*radius,edge=best;
        double[] vertex=null,projected={x,z};
        for(var r:regions){
            if(r.id().equals(excluded)||r.outline().isEmpty())continue;
            var a=r.outline().get(r.outline().size()-1);
            for(var b:r.outline()){
                double dx=x-a[0],dz=z-a[1],dist=dx*dx+dz*dz;
                if(dist<best){best=dist;vertex=a;}
                double u=b[0]-a[0],v=b[1]-a[1],len=u*u+v*v;
                if(len>0){
                    double t=(dx*u+dz*v)/len;
                    if(t>0&&t<1){
                        double d=(dx-u*t)*(dx-u*t)+(dz-v*t)*(dz-v*t);
                        if(d<edge){edge=d;projected=new double[]{a[0]+u*t,a[1]+v*t};}
                    }
                }
                a=b;
            }
        }
        return vertex==null?projected:vertex.clone();
    }
}
