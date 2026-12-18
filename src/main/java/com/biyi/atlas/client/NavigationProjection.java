package com.biyi.atlas.client;

/** GUI coordinates, with clockwise angles measured from the upward arrow. */
final class NavigationProjection {
    record Point(int x, int y, boolean edge, float rotation) {}
    record Bounds(int left, int top, int right, int bottom) {
        boolean contains(int x, int y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }
    }

    /** Coordinates relative to the minimap centre, after the same rotation as the terrain. */
    static Point minimap(double dx,double dy,float heading,int size,boolean caption){
        double angle=Math.toRadians(heading);
        double x=dx*Math.cos(angle)+dy*Math.sin(angle);
        double y=dy*Math.cos(angle)-dx*Math.sin(angle);
        int half=size/2;
        double rim=Math.max(1,half-7);
        double lower=caption?Math.max(1,half-18):rim;
        double scale=Math.min(1,Math.min(rim/Math.abs(x),(y>0?lower:rim)/Math.abs(y)));
        // Leave the orientation initial at the top left readable.
        if(x<0&&y<0&&half>20)scale=Math.min(scale,(half-18)/Math.min(-x,-y));
        return new Point((int)Math.round(x*scale),(int)Math.round(y*scale),scale<1,
                (float)Math.toDegrees(Math.atan2(x,-y)));
    }

    private static int bottomInset(int height){return Math.min(65,height/2-24);}

    // Keep names above visible entities by default. A label must not cover its own glyph,
    // the minimap or the vanilla health, food and hotbar area.
    static Bounds label(Point point,int width,int height,int w,Bounds map){
        int x=point==null?width/2:point.x,y=point==null?-4:point.y;
        boolean above=point!=null&&(!point.edge||y>height/2);
        for(int i=0;i<4;i++){
            int left=i==2?x+13:i==3?x-w-13:x-w/2;
            int top=i>=2?y-12:(above==(i==0)?y-36:y+12);
            if(top<4||top+24>height-4)continue;
            if(map!=null&&top<map.bottom&&top+24>map.top){
                if(map.left>0)left=Math.min(left,map.left-w);
                else left=Math.max(left,map.right);
            }
            left=Math.max(4,Math.min(width-w-4,left));
            if(map!=null&&left<map.right&&left+w>map.left&&top<map.bottom&&top+24>map.top)continue;
            if(left<width/2+100&&left+w>width/2-100&&top+24>height-bottomInset(height)+10)continue;
            if(left<width/2+8&&left+w>width/2-8&&top<height/2+8&&top+24>height/2-8)continue;
            if(i>=2&&left<x+10&&left+w>x-10)continue;
            return new Bounds(left,top,left+w,top+24);
        }
        return null;
    }

    // Use the homogeneous numerator for direction. Dividing by negative w mirrors behind-camera targets.
    static Point project(double clipX, double clipY, double w, int width, int height, Bounds map) {
        if (!Double.isFinite(clipX) || !Double.isFinite(clipY) || !Double.isFinite(w)) return null;
        double dx = clipX * width * .5, dy = -clipY * height * .5;
        if (w < 0) {
            // Keep a directly rearward target below the player even with small pitch changes.
            dy = Math.max(dy, -w * height * .5);
        }
        return locate(dx, dy, w, width, height, map);
    }

    static float opacity(double distance, boolean label) {
        double start = label ? 2.5 : 1.25;
        double end = label ? 5 : 3.25;
        double t = Math.min(1, Math.max(0, (distance - start) / (end - start)));
        return (float)(t * t * (3 - 2 * t));
    }

    private static Point locate(double dx, double dy, double w, int width, int height, Bounds map) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || width < 64 || height < 96) return null;
        double cx = width * .5, cy = height * .5;
        if (w > .01) {
            double x=cx+dx/w, y=cy+dy/w;
            if(x>=9 && x<=width-9 && y>=9 && y<=height-9 &&
                    (Math.abs(x-cx)>102 || y<=height-bottomInset(height)) &&
                    (map==null || !map.contains((int)Math.round(x),(int)Math.round(y)))) {
                return new Point((int)Math.round(x),(int)Math.round(y),false,0);
            }
        }
        if (Math.abs(dx) + Math.abs(dy) < 1e-6) {
            if (w > .01) return new Point((int)cx, (int)cy, false, 0);
            dx = 0;
            dy = 1;
        }
        double vertical = dy < 0 ? cy - 14 : cy - bottomInset(height);
        double limit = Math.min((cx - 14) / Math.abs(dx), vertical / Math.abs(dy));
        if (map != null) {
            // Intersect the ray with the minimap before the screen edge, keeping the arrow on course.
            double enterX = dx == 0 ? Double.NEGATIVE_INFINITY : ((dx > 0 ? map.left : map.right) - cx) / dx;
            double enterY = dy == 0 ? Double.NEGATIVE_INFINITY : ((dy > 0 ? map.top : map.bottom) - cy) / dy;
            double enter = Math.max(enterX, enterY);
            if (enter > 0 && enter < limit &&
                    map.contains((int)Math.round(cx + dx * enter), (int)Math.round(cy + dy * enter))) limit = enter;
        }
        return new Point((int)Math.round(cx + dx * limit), (int)Math.round(cy + dy * limit),
                true, (float)Math.toDegrees(Math.atan2(dx, -dy)));
    }
}
