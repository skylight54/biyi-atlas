package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** A floor belongs to one polygon and uses that polygon's inclusive Y interval. */
record RegionModelFloor(AtlasRegion region,AtlasRegion.LocalFloor layer) {
    String label(){return region.name()+" · "+layer.name();}

    static final class Volume {
        final RegionModelFloor floor;
        final List<BlockPos> faces=new ArrayList<>();
        final Vector3f min=new Vector3f(Float.POSITIVE_INFINITY),max=new Vector3f(Float.NEGATIVE_INFINITY);
        private final LongOpenHashSet cells=new LongOpenHashSet();
        private List<BlockPos> members=new ArrayList<>();
        private static final Direction[] SIDES=Direction.values();
        private final BlockPos.MutableBlockPos neighbor=new BlockPos.MutableBlockPos();
        private final Iterator<BlockPos> scan;
        private final BlockPos origin;
        private int swept;
        private int examined;
        private volatile boolean cancelled;
        Volume(RegionModelFloor floor,Map<BlockPos,BlockState> blocks,BlockPos origin){
            this.floor=floor;this.origin=origin;scan=blocks.keySet().iterator();
        }
        // Published maps are immutable during a scan. The viewer replaces the map on revision changes.
        CompletableFuture<Void> prepare(Map<BlockPos,BlockState> blocks){
            return CompletableFuture.runAsync(()->{
                while(!cancelled&&!advance(blocks)){
                    // Check cancellation between the same bounded slices used by the editor.
                }
            });
        }
        void cancel(){cancelled=true;}
        boolean advance(Map<BlockPos,BlockState> blocks){
            if(members==null)return true;
            long deadline=System.nanoTime()+2_000_000L;
            var layer=floor.layer;
            while(scan.hasNext()){
                var pos=scan.next();
                if(pos.getY()>=layer.minY()&&pos.getY()<=layer.maxY()&&floor.region.contains(pos.getX()+.5,pos.getZ()+.5)){
                    cells.add(pos.asLong());members.add(pos);
                    int x=pos.getX()-origin.getX(),y=pos.getY()-origin.getY(),z=pos.getZ()-origin.getZ();
                    min.set(Math.min(min.x,x),Math.min(min.y,y),Math.min(min.z,z));
                    max.set(Math.max(max.x,x+1),Math.max(max.y,y+1),Math.max(max.z,z+1));
                }
                if((++examined&1023)==0 && System.nanoTime()>deadline)return false;
            }
            while(swept<members.size()){
                var pos=members.get(swept++);
                for(var side:SIDES){
                    neighbor.setWithOffset(pos,side);
                    if(!contains(neighbor)||!blocks.get(neighbor).canOcclude()){faces.add(pos);break;}
                }
                if((swept&1023)==0 && System.nanoTime()>deadline)return false;
            }
            members=null;
            return true;
        }
        int size(){return cells.size();}
        boolean contains(BlockPos pos){return cells.contains(pos.asLong());}
    }
}
