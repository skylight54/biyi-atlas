package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import java.util.List;
import java.util.function.Predicate;

final class PlayerMapLayout {
    record Position(int x, int y) {}

    static Position card(int width,int height,int w,int h,int ax,int ay) {
        int side=ax+10+w<=width-3 ? ax+10 : ax-w-10;
        int x=Math.max(3,Math.min(width-w-3,side));
        int top=ay-h/2;
        if(ax>=x && ax<x+w)top=ay+8+h<=height-15 ? ay+8 : ay-h-16;
        return new Position(x,Math.max(23,Math.min(height-h-15,top)));
    }

    static int scaleBlocks(double zoom) {
        double target=64/zoom;
        double unit=Math.pow(10,Math.floor(Math.log10(target)));
        int step=target>=5*unit?5:target>=2*unit?2:1;
        return Math.max(1,(int)(step*unit));
    }

    static String progress(List<AtlasPlace> places,AtlasRegion region,Predicate<AtlasPlace> visible,AtlasMapData data){
        int found=0,total=0;
        for(var place:places){
            if(!place.interactive() || !region.contains(place.x(),place.z()) || !visible.test(place))continue;
            total++;
            if(data.has((int)Math.floor(place.x()/16),(int)Math.floor(place.z()/16)))found++;
        }
        return total==0?"暂无可见地标":"已探索地标 "+found+" / "+total;
    }
}
