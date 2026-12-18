package com.biyi.atlas.server;

import com.biyi.atlas.map.AtlasPlace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Resolve a published identity again at click time, including a following NPC's current block. */
public final class MarkerTravel {
    private MarkerTravel(){}
    private static final Map<ServerPlayer,Integer> attempts=new WeakHashMap<>();
    private static final String DENIED="当前不能传送到此路标";
    public static String request(ServerPlayer player,String key,boolean author,ResourceLocation dim,double x,double z){
        if(!player.isAlive()||player.isPassenger()||player.isSleeping())return DENIED;
        if((author||key.isEmpty())&&!player.isCreative())return DENIED;
        int tick=player.tickCount;
        Integer last=attempts.get(player);
        if(last!=null&&tick>=last&&tick-last<60)return "传送冷却中，请稍候";
        attempts.put(player,tick);
        var server=player.server;
        Integer y=null;
        int layer=0;
        Set<String> visible=Set.of();
        if(!key.isEmpty()){
            try{
                AtlasRegionRegistry.refreshIfStale(server);
                var root=GsonHelper.parse(AtlasRegionRegistry.rawContentText(server));
                var rows=AtlasElementService.section(root,"Places","places");
                if(rows==null)return DENIED;
                AtlasPlace source=null;
                for(var row:rows.getAsJsonArray()){
                    if(!row.isJsonObject())continue;
                    var p=AtlasPlace.fromJson(row.getAsJsonObject());
                    if(p!=null&&key.equals(p.key())){
                        if(source!=null)return DENIED;
                        source=p;
                    }
                }
                if(source==null)return author?"路标尚未同步，请稍后重试":DENIED;
                visible=AtlasVisibilityService.visibleFor(player);
                var target=new NpcAudience(root,visible).travelTarget(player,source,author);
                if(target==null)return author?"跟随的 NPC 未加载或已离开":DENIED;
                x=target.x();z=target.z();y=target.blockY();dim=target.dimension();layer=target.layer();
            }catch(RuntimeException invalid){return DENIED;}
        }else if(!author)return DENIED;
        if(dim==null||!Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>=29999984||Math.abs(z)>=29999984)return DENIED;
        if(!author&&(!player.level().dimension().location().equals(dim)||locked(dim,layer,x,z,visible)))return DENIED;
        var level=server.getLevel(ResourceKey.create(Registries.DIMENSION,dim));
        if(level==null)return DENIED;
        var origin=BlockPos.containing(x,0,z);
        if(!level.getWorldBorder().isWithinBounds(origin))return DENIED;
        if(y!=null&&(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight()))return "路标高度超出世界范围";
        // Keep explicit heights near the authored floor. Never silently fall back to the canopy.
        for(int radius=0;radius<=2;radius++)for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
            var col=origin.offset(dx,0,dz);
            double tx=col.getX()+.5,tz=col.getZ()+.5;
            if(!level.getWorldBorder().isWithinBounds(col)||!author&&locked(dim,layer,tx,tz,visible))continue;
            // Level.getHeight returns minBuildHeight for an unloaded chunk. Resolve the
            // authorized column first, then read the first air block above its surface.
            int foot=y!=null ? y : level.getChunk(col.getX() >> 4, col.getZ() >> 4)
                    .getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col.getX() & 15, col.getZ() & 15) + 1;
            if (foot <= level.getMinBuildHeight()) continue;
            for(int dy:new int[]{0,1,-1,2,-2}){
                var pos=col.atY(foot+dy);
                if(!safe(level,pos,player))continue;
                player.teleportTo(level,tx,pos.getY(),tz,player.getYRot(),player.getXRot());
                player.fallDistance=0;
                return "";
            }
        }
        return "路标附近没有安全落脚点";
    }
    private static boolean locked(ResourceLocation dim,int layer,double x,double z,Set<String> visible){
        for(var r:AtlasRegionRegistry.entries())if(r.layer()==layer&&dim.toString().equals(r.dimension())
                &&!visible.contains(r.id())&&r.outline().size()>=3&&AtlasElementService.contains(r.outline(),x,z))return true;
        return false;
    }
    private static boolean safe(ServerLevel level,BlockPos feet,ServerPlayer player){
        if(level.isOutsideBuildHeight(feet.below())||level.isOutsideBuildHeight(feet.above()))return false;
        var base=feet.below();
        if(!level.getBlockState(base).isFaceSturdy(level,base,Direction.UP))return false;
        for(var pos:List.of(base,feet,feet.above())){
            var state=level.getBlockState(pos);
            if(!state.getFluidState().isEmpty()||state.is(Blocks.MAGMA_BLOCK)||state.is(Blocks.CACTUS)
                    ||state.is(Blocks.CAMPFIRE)||state.is(Blocks.SOUL_CAMPFIRE)||state.is(Blocks.FIRE)
                    ||state.is(Blocks.SOUL_FIRE)||state.is(Blocks.POWDER_SNOW)||state.is(Blocks.SWEET_BERRY_BUSH)
                    ||state.is(Blocks.WITHER_ROSE)||state.is(Blocks.NETHER_PORTAL)||state.is(Blocks.END_PORTAL))return false;
        }
        var box=new AABB(feet).inflate(-.15,0,-.15).expandTowards(0,.85,0);
        return level.noCollision(player,box)&&level.getEntities(player,box,e->e.isAlive()&&!e.isSpectator()).isEmpty();
    }
}
