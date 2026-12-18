package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import java.util.List;
import java.util.function.Predicate;

final class PlayerMapLayout {
    record Position(int x, int y) {}

    // Keep the same hit boxes through every quest transition, even while toasts slide in and out.
    record Toolbar(int right, boolean compact, boolean wrapped, int menuTop) {
        int start() { return wrapped ? 31 : right - (compact ? 126 : 189); }
        int regions() { return wrapped ? 60 : right - (compact ? 97 : 151); }
        int overview() { return wrapped ? 2 : right - (compact ? 68 : 112); }
        int more() { return wrapped ? 31 : right - (compact ? 39 : 54); }
        int close() { return wrapped ? 60 : right - (compact ? 19 : 27); }
        int lowerRow() { return wrapped ? 21 : 1; }
    }

    static Toolbar toolbar(int width, boolean questNotifications, boolean multiplayer) {
        // Vanilla chat notices span 230 units. Quest notices span 160 and can stack below them.
        int available = width - (multiplayer ? 232 : questNotifications ? 162 : 0);
        boolean wrapped = available < 158;
        int right = wrapped ? width-162 : Math.min((width+189)/2,available);
        if (!questNotifications && !multiplayer) right=width;
        return new Toolbar(right, right < 236 || wrapped, wrapped, wrapped ? 46 : 24);
    }

    // Test nearby positions in order, with room for the text backing and border.
    private static final int[][] LABEL_OFFSETS={{0,0},{0,16},{0,-16},{-18,0},{18,0},
            {-18,16},{18,16},{-18,-16},{18,-16},{0,28},{0,-28},{-30,0},{30,0},
            {-20,28},{20,28},{-20,-28},{20,-28},{0,36},{0,-36},
            {40,0},{-40,0},{40,20},{-40,20},{0,46},{0,-46}};
    interface LabelSurface {boolean contains(int x,int y);}
    static Position regionLabel(int width,int height,int ax,int ay,int w,List<int[]> occupied,LabelSurface terrain){
        if(ax<0||ax>=width||ay<22||ay>=height-13||w>width-8)return null;
        Position chosen=null;
        search:for(var d:LABEL_OFFSETS){
            int x=Math.max(4+w/2,Math.min(width-4-w/2,ax+d[0]));
            int y=ay-5+d[1];
            if(y<25||y+11>height-13||Math.abs(x-ax)>Math.max(40,w/2))continue;
            int left=x-w/2-2,right=x+w/2+2;
            if(right>width-48&&y<61||right>width-112&&y+13>height-62)continue;
            for(var r:occupied)
                if(left<r[2]&&right>r[0]&&y-3<r[3]&&y+13>r[1])continue search;
            if(terrain==null||terrain.contains(x,y+5)){
                chosen=new Position(x,y);
                break;
            }
            if(chosen==null)chosen=new Position(x,y);
        }
        if(chosen!=null)occupied.add(new int[]{chosen.x-w/2-2,chosen.y-3,chosen.x+w/2+2,chosen.y+13});
        return chosen;
    }

    static boolean fitsRegion(double blocksWide,double blocksDeep,double zoom,int labelWidth){
        return blocksWide*zoom>=labelWidth&&blocksDeep*zoom*InkReliefRaster.DEPTH>=16;
    }

    static Position card(int width,int height,int w,int h,int ax,int ay) {
        return card(width,height,w,h,ax,ay,-100,-100);
    }
    static Position card(int width,int height,int w,int h,int ax,int ay,int playerX,int playerY) {
        return card(width,height,w,h,ax,ay,playerX,playerY,23,0);
    }
    static Position card(int width,int height,int w,int h,int ax,int ay,int playerX,int playerY,
                         int menuTop,int notificationWidth) {
        int right=ax+10,left=ax-w-10,top=ay-h/2;
        boolean controls=right+w>width-112&&top+h>height-62;
        boolean compass=right+w>width-48&&top<60;
        boolean avatar=playerX>=right-14&&playerX<right+w+14&&playerY>=top-14&&playerY<top+h+14;
        int side=right+w<=width-3&&(!(controls||compass||avatar)||left<3)?right:left;
        int x=Math.max(3,Math.min(width-w-3,side));
        // Keep the card out of the right-hand toast stack without covering the selected pin.
        if(notificationWidth>0 && x+w>width-notificationWidth && top<162 && left>=3)
            x=Math.max(3,Math.min(left,width-notificationWidth-w));
        int low=menuTop,high=height-h-15;
        if(notificationWidth>0 && x+w>width-notificationWidth && top<162) {
            int below=Math.min(162,height-h-62);
            if(below>=low)low=below;
        }
        if(x+w>width-112&&height-h-62>=low)high=height-h-62;
        if(x+w>width-48&&high>=60)low=60;
        int y=Math.max(low,Math.min(high,top));
        if(playerX>=x-14&&playerX<x+w+14&&playerY>=y-14&&playerY<y+h+14){
            if(playerY+15<=high)y=playerY+15;
            else if(playerY-15-h>=low)y=playerY-15-h;
        }
        return new Position(x,y);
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
