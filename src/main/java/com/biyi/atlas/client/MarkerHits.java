package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasPlace;
import com.biyi.atlas.map.AtlasWaypoint;
import java.util.ArrayList;
import java.util.Comparator;

/** Screen-space hit testing. Map glyphs sit above their world anchor. */
final class MarkerHits {
    record Hit(AtlasPlace place,AtlasWaypoint pin,boolean own,double distance,int order){}
    private static final Comparator<Hit> PRIORITY=Comparator.comparingDouble(Hit::distance)
            .thenComparing(Comparator.comparingInt(Hit::order).reversed());
    private final double x,y;
    private final ArrayList<Hit> hits=new ArrayList<>();
    MarkerHits(double x,double y){this.x=x;this.y=y;}
    void add(AtlasPlace place,AtlasWaypoint pin,boolean own,double sx,double sy,int size){
        double dx=x-sx,dy=y-sy+size*.5;
        if(Math.abs(dx)<=size*.5+1 && Math.abs(dy)<=size*.5+1)
            hits.add(new Hit(place,pin,own,dx*dx+dy*dy,hits.size()));
    }
    Hit choose(AtlasPlace previous,AtlasWaypoint old,boolean own){
        if(hits.isEmpty())return null;
        // Equal distances prefer the topmost (last drawn) glyph.
        hits.sort(PRIORITY);
        for(int i=0;i<hits.size();i++){
            var h=hits.get(i);
            if((previous!=null&&previous.equals(h.place))||(old!=null&&old.equals(h.pin)&&own==h.own))
                return hits.get((i+1)%hits.size());
        }
        return hits.get(0);
    }
    int size(){return hits.size();}
}
