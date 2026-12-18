package com.biyi.atlas.map;

import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import java.util.*;

/** Aggregates saved 1.20 section palettes inside an author's polygon, including blocks under a canopy. */
public final class LandmarkSurvey {
    private enum Kind { LOG, LEAF, PLANK, SLAB, STAIR, OTHER }
    private record Material(Kind kind, String name, String facing, boolean upright) {}
    private final AtlasRegion area;
    private final Map<Integer,int[]> bands = new TreeMap<>();
    private final Map<String,Integer> stairs = new TreeMap<>(), facings = new TreeMap<>();
    private record Step(int x,int y,int z) {
        Step higher(String facing) {
            return switch (facing) {
                case "north" -> new Step(x,y+1,z-1);
                case "south" -> new Step(x,y+1,z+1);
                case "west" -> new Step(x-1,y+1,z);
                case "east" -> new Step(x+1,y+1,z);
                default -> null;
            };
        }
    }
    private final Map<Step,String> steps = new HashMap<>();
    private boolean truncated;
    private int read, missing, bestCount, bestX, bestZ, bestMin, bestMax;

    public LandmarkSurvey(AtlasRegion area) { this.area=area; }

    public List<ChunkPos> chunks() {
        var b=area.bounds();
        for(double v:b) if(!Double.isFinite(v) || Math.abs(v)>30000000) throw new IllegalArgumentException("无效区域边界");
        int x0=(int)Math.floor(b[0]/16), x1=(int)Math.floor(b[2]/16);
        int z0=(int)Math.floor(b[1]/16), z1=(int)Math.floor(b[3]/16);
        if ((long)(x1-x0+1)*(z1-z0+1)>1024 || area.outline().size()>2048)
            throw new IllegalArgumentException("请选择范围更小的建筑子区");
        var list=new ArrayList<ChunkPos>();
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) list.add(new ChunkPos(x,z));
        return list;
    }

    private static Material material(CompoundTag entry) {
        String name=entry.getString("Name");
        Kind kind=Kind.OTHER;
        if(name.endsWith("_log") || name.endsWith("_wood") || name.endsWith("_stem") || name.endsWith("_hyphae")) kind=Kind.LOG;
        else if(name.endsWith("_leaves") || name.endsWith(":nether_wart_block") || name.endsWith(":warped_wart_block")) kind=Kind.LEAF;
        else if(name.endsWith("_planks")) kind=Kind.PLANK;
        else if(name.endsWith("_slab")) kind=Kind.SLAB;
        else if(name.endsWith("_stairs")) kind=Kind.STAIR;
        var props=entry.getCompound("Properties");
        return new Material(kind,name,props.getString("facing"),"bottom".equals(props.getString("half")));
    }

    public void accept(ChunkPos pos, CompoundTag chunk) {
        boolean[] inside=new boolean[256];
        boolean needed=false;
        for(int i=0;i<256;i++) {
            inside[i]=area.contains(pos.getMinBlockX()+(i&15)+.5,pos.getMinBlockZ()+(i>>4)+.5);
            needed |= inside[i];
        }
        if(!needed) return;
        if(chunk==null || !Set.of("full","minecraft:full").contains(chunk.getString("Status"))) { missing++;return; }
        if(chunk.getInt("xPos")!=pos.x || chunk.getInt("zPos")!=pos.z) throw new IllegalArgumentException("区块坐标不匹配");
        read++;
        int[] logs=new int[256], min=new int[256], max=new int[256];
        Arrays.fill(min,Integer.MAX_VALUE); Arrays.fill(max,Integer.MIN_VALUE);
        for(var item:chunk.getList("sections",Tag.TAG_COMPOUND)) {
            var section=(CompoundTag)item;
            var states=section.getCompound("block_states");
            var entries=states.getList("palette",Tag.TAG_COMPOUND);
            var palette=new Material[entries.size()];
            boolean relevant=false;
            for(int i=0;i<palette.length;i++) {
                palette[i]=material(entries.getCompound(i)); relevant |= palette[i].kind!=Kind.OTHER;
            }
            if(!relevant) continue;
            int bits=Math.max(4,32-Integer.numberOfLeadingZeros(palette.length-1)), per=64/bits;
            long[] data=states.getLongArray("data");
            if(palette.length>1 && data.length!=(4096+per-1)/per) throw new IllegalArgumentException("无法解码区块方块表");
            for(int i=0;i<4096;i++) {
                int col=i&255;
                if(!inside[col])continue;
                int index=palette.length==1?0:(int)((data[i/per]>>>((i%per)*bits))&((1L<<bits)-1));
                var m=palette[index];
                if(m.kind==Kind.OTHER)continue;
                int y=16*section.getByte("Y")+(i>>8);
                bands.computeIfAbsent(Math.floorDiv(y,8)*8,key->new int[5])[m.kind.ordinal()]++;
                if(m.kind==Kind.LOG) { logs[col]++; min[col]=Math.min(min[col],y); max[col]=Math.max(max[col],y); }
                if(m.kind==Kind.STAIR) {
                    stairs.merge(m.name,1,Integer::sum);
                    if(m.upright) {
                        facings.merge(m.facing,1,Integer::sum);
                        if (steps.size()<131072) steps.put(new Step(pos.getMinBlockX()+(col&15),y,pos.getMinBlockZ()+(col>>4)),m.facing);
                        else truncated=true;
                    }
                }
            }
        }
        for(int i=0;i<256;i++) if(logs[i]>bestCount) {
            bestCount=logs[i];bestX=pos.getMinBlockX()+(i&15);bestZ=pos.getMinBlockZ()+(i>>4);bestMin=min[i];bestMax=max[i];
        }
    }

    /** Direct upward neighbours only. Flat landings and collision clearance require a separate traversal check. */
    private com.google.gson.JsonArray stairRuns() {
        var runs=new ArrayList<List<Step>>();
        var intermediate=new HashSet<Step>();
        steps.forEach((pos,facing)->intermediate.add(pos.higher(facing)));
        for (var start:steps.keySet()) {
            if(intermediate.contains(start))continue;
            var run=new ArrayList<Step>();
            for (var p=start; steps.containsKey(p); p=p.higher(steps.get(p))) run.add(p);
            if(run.size()>=4)runs.add(run);
        }
        runs.sort(Comparator.<List<Step>>comparingInt(List::size).reversed()
                .thenComparingInt(r->r.get(0).y).thenComparingInt(r->r.get(0).x).thenComparingInt(r->r.get(0).z));
        var out=new com.google.gson.JsonArray();
        var kept=new ArrayList<Step>();
        for(var run:runs){
            var from=run.get(0);
            if(kept.stream().anyMatch(p->Math.abs(p.y-from.y)<3 && Math.hypot(p.x-from.x,p.z-from.z)<5))continue;
            var row=new JsonObject();var gson=new com.google.gson.Gson();
            var last=run.get(run.size()-1);
            row.add("fromXYZ",gson.toJsonTree(new int[]{from.x,from.y,from.z}));
            row.add("toXYZ",gson.toJsonTree(new int[]{last.x,last.y,last.z}));
            row.addProperty("steps",run.size());out.add(row);kept.add(from);
            if(out.size()==12)break;
        }
        return out;
    }
    public JsonObject summary() {
        var out=new JsonObject(); out.addProperty("region",area.id());out.addProperty("savedChunks",read);out.addProperty("missingChunks",missing);
        if(bestCount>0){
            var col=new JsonObject();col.addProperty("x",bestX);col.addProperty("z",bestZ);
            col.addProperty("minY",bestMin);col.addProperty("maxY",bestMax);col.addProperty("logBlocks",bestCount);
            out.add("densestLogColumn",col);
        }
        var gson=new com.google.gson.Gson();
        out.add("adjacentAscendingRuns",stairRuns());out.addProperty("stairSampleTruncated",truncated);
        out.add("stairMaterials",gson.toJsonTree(stairs));out.add("uprightStairFacings",gson.toJsonTree(facings));
        var rows=new com.google.gson.JsonArray();
        for(var entry:bands.entrySet()){
            var row=new JsonObject();row.addProperty("minY",entry.getKey());
            for(var k:Kind.values()) if(k!=Kind.OTHER) row.addProperty(k.name().toLowerCase(Locale.ROOT),entry.getValue()[k.ordinal()]);
            rows.add(row);
        }
        out.add("eightBlockBands",rows);
        return out;
    }
}
