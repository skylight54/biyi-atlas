package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasWaypoint;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** 玩家正在"追踪"的目标：地图上点一下地点/路标就设为它，关掉地图后 HUD 会指路。 */
public final class AtlasTracker {

    public record Entrance(UUID building, String region, BlockPos position, String floor) {}
    public record Target(String name, ResourceLocation dimension, double x, double z, int rgb, boolean teleport,
                         Entrance entrance) {
        public Target(String name,ResourceLocation dimension,double x,double z,int rgb,boolean teleport){
            this(name,dimension,x,z,rgb,teleport,null);
        }
    }
    record EntranceHint(int horizontal,int vertical,boolean bearing,boolean arrived) {
        String text(){
            if(arrived)return "已到入口附近";
            return "水平 "+horizontal+" 格"+(Math.abs(vertical)<=2?"":" · "+(vertical>0?"上方 ":"下方 ")+Math.abs(vertical)+" 格");
        }
    }
    static EntranceHint entranceHint(Target target,double x,double y,double z){
        double horizontal=Math.hypot(target.x-x,target.z-z);
        double vertical=target.entrance.position.getY()+.5-y;
        return new EntranceHint((int)Math.round(horizontal),(int)Math.round(vertical),horizontal>=3,
                horizontal<3 && Math.abs(vertical)<=2);
    }
    static Target buildingEntrance(String name,ResourceLocation dim,Entrance entrance){
        BlockPos pos=entrance.position;
        return new Target(name,dim,pos.getX()+.5,pos.getZ()+.5,0x9aeccf,false,entrance);
    }
    static boolean trackingEntrance(String region,UUID building){
        var active=target();
        return active!=null&&active.entrance!=null&&active.entrance.region.equals(region)&&active.entrance.building.equals(building);
    }

    private static Target target;
    private static AtlasWaypoint trackedPin;
    private static boolean privatePin;
    static boolean trackingPin(ResourceLocation dimension,AtlasWaypoint pin,boolean own){
        return trackedPin!=null&&privatePin==own&&target.dimension().equals(dimension)&&trackedPin.equals(pin);
    }
    static void trackPin(ResourceLocation dimension,AtlasWaypoint pin,boolean own){
        set(new Target(pin.name(),dimension,pin.x(),pin.z(),0xffefc083,false));
        trackedPin=pin;
        privatePin=own;
    }
    static boolean active() { return target != null; }
    private static com.biyi.atlas.map.AtlasPlace trackedPlace;
    private static String quest="";
    private static String previousStage="";
    static boolean tracking(com.biyi.atlas.map.AtlasPlace p){
        return trackedPlace!=null&&p!=null&&trackedPlace.key().equals(p.key());
    }
    static String stage(){return quest.isEmpty()?"":previousStage;}
    static com.biyi.atlas.map.AtlasPlace trackedPlace(){return trackedPlace;}
    record Anchor(double x, double z, Double foot, double lift) {}
    static boolean estimatedHeight(){return trackedPin!=null&&trackedPin.mapY()!=null;}
    static Anchor anchor(Target active,float tick){
        if(active==target&&estimatedHeight())return new Anchor(active.x,active.z,trackedPin.mapY(),.5);
        var entity=PlayerMarkers.liveEntity(trackedPlace);
        if(entity!=null){
            var pos=entity.getPosition(tick);
            return new Anchor(pos.x,pos.z,pos.y,entity.getBbHeight()+.30);
        }
        Integer y=trackedPlace==null?null:trackedPlace.blockY();
        if(active.entrance()!=null)y=active.entrance().position().getY();
        return new Anchor(active.x(),active.z(),y==null?null:y.doubleValue(),
                trackedPlace!=null&&trackedPlace.isNpc()?2.25:.5);
    }
    public static void trackPlace(com.biyi.atlas.map.AtlasPlace p){
        set(new Target(p.name(),p.dimension(),p.x(),p.z(),p.rgb(),p.isTeleport()));
        trackedPlace=p;
        previousStage=PlayerMarkers.stage(p);
        if(!previousStage.equals("已完成"))quest=PlayerMarkers.group(p);
    }

    private AtlasTracker() {
    }

    public static Target target() {
        if(trackedPin!=null&&!AtlasVisibility.visible(AtlasVisibility.Kind.WAYPOINT,null,trackedPin.x(),
                trackedPin.z(),false,target.dimension,trackedPin.layer()))clear();
        if(target!=null && target.entrance!=null && !entranceVisible(target))clear();
        var p=trackedPlace;
        if(p!=null){
            var live=PlayerMarkers.current(p);
            if(!quest.isEmpty()&&(live==null||!quest.equals(PlayerMarkers.group(live))||
                    !previousStage.equals(PlayerMarkers.stage(live)))){
                var options=PlayerMarkers.objectives(p.dimension(),quest);
                if(options.isEmpty()){clear();return null;}
                live=options.get(0);
                trackPlace(live);
            }
            if(live==null||!live.interactive()||!AtlasVisibility.visible(AtlasVisibility.Kind.PLACE,live.region(),
                    live.x(),live.z(),false,live.dimension(),live.layer()))clear();
            else if(!p.equals(live))trackPlace(live);
        }
        return target;
    }
    private static boolean entranceVisible(Target candidate){
        if(!AtlasVisibility.regionVisible(candidate.entrance.region))return false;
        for(var region:AtlasContent.get().regionsAt(candidate.dimension,0)){
            if((!region.isChild()||region.childLocksContent()) && !AtlasVisibility.regionVisible(region.id())
                    && region.contains(candidate.x,candidate.z))return false;
        }
        return true;
    }

    public static void set(Target newTarget) {
        quest="";previousStage="";trackedPlace=null;trackedPin=null;target = newTarget;
    }

    public static void clear() {
        set(null);
    }
}
