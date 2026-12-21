package com.biyi.atlas.map;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Set;

/** 四格采样网格，独立于历史 biome 调色板；有符号高度支持负 Y。 */
public final class TerrainSurvey {
    public static final int SPACING = 4;
    public static final int LAND = 0, WATER = 1, FOREST = 2, SNOW = 3, SAND = 4, LAVA = 5, BUILDING = 6;
    private final Long2IntOpenHashMap structures = new Long2IntOpenHashMap();
    public boolean hasStructureChunk(int cx,int cz) {
        for(int z=0;z<4;z++)for(int x=0;x<4;x++)
            if(!structures.containsKey(AtlasMapData.key(cx*4+x,cz*4+z)))return false;
        return true;
    }
    public void invalidateStructureChunk(int cx,int cz){
        for(int z=0;z<4;z++)for(int x=0;x<4;x++)structures.remove(AtlasMapData.key(cx*4+x,cz*4+z));
    }
    public void putStructure(int gx,int gz,int mask) {
        structures.put(AtlasMapData.key(gx,gz),mask&65535);
        for(int tz=Math.floorDiv(gz-2,32);tz<=Math.floorDiv(gz+2,32);tz++)
            for(int tx=Math.floorDiv(gx-2,32);tx<=Math.floorDiv(gx+2,32);tx++)
                tileRevisions.merge(AtlasMapData.key(tx,tz),1,Integer::sum);
    }
    public boolean buildingAt(int wx,int wz) {
        int mask=structures.get(AtlasMapData.key(Math.floorDiv(wx,4),Math.floorDiv(wz,4)));
        int bit=Math.floorMod(wz,4)*4+Math.floorMod(wx,4);
        return (mask&(1<<bit))!=0;
    }
    private final Long2IntOpenHashMap samples = new Long2IntOpenHashMap();
    private final Long2ObjectOpenHashMap<ReliefBlocks.Cell> relief = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<int[]> ground = new Long2ObjectOpenHashMap<>();

    private final Long2ObjectOpenHashMap<int[]> scenes = new Long2ObjectOpenHashMap<>();

    public boolean hasScene(){return !scenes.isEmpty();}
    public int[] sceneAt(int gx,int gz){return scenes.get(AtlasMapData.key(gx,gz));}
    public void putScene(int gx,int gz,int[] columns){
        long key=AtlasMapData.key(gx,gz);
        if(columns==null)scenes.remove(key);
        else if(columns.length==16)scenes.put(key,columns);
    }

    /** The 16 column samples are shared as an immutable snapshot. */
    public int[] groundAt(int gx,int gz){return ground.get(AtlasMapData.key(gx,gz));}

    public void putGround(int gx,int gz,int[] columns){
        long key=AtlasMapData.key(gx,gz);
        if(columns==null)ground.remove(key);
        else if(columns.length==16)ground.put(key,columns);
    }

    /** Run arrays are immutable snapshots, shared with the background rasterizer. */
    public ReliefBlocks.Cell reliefAt(int gx, int gz) {
        return relief.get(AtlasMapData.key(gx, gz));
    }

    public void putRelief(int gx, int gz, ReliefBlocks.Cell cell) {
        long key = AtlasMapData.key(gx, gz);
        if (cell == null || cell.runs().length == 0) relief.remove(key);
        else {
            relief.put(key, cell);
            // Tall canopies can exceed the geometry sampler's vertical range.
            // Keep measured ground only where the runs end above it.
            int[] fine=ground.get(key);
            if(fine!=null){
                int[] runs=cell.runs();
                boolean needed=false;
                for(int i=0,j=0;i<16;i++){
                    if(fine[i]==ReliefGround.NONE)continue;
                    while(j<runs.length&&ReliefBlocks.column(runs[j])<i)j++;
                    if(j==runs.length||ReliefBlocks.column(runs[j])!=i||ReliefBlocks.bottom(runs[j])>ReliefGround.height(fine[i])){
                        needed=true;
                        break;
                    }
                }
                if(!needed)ground.remove(key);
            }
        }
    }

    public Set<BlockState> reliefMaterials() {
        Set<BlockState> states = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for(var cell:relief.values()){
            if(cell.materials()==null)continue;
            for(var state:cell.materials())if(state!=null)states.add(state);
        }
        return states;
    }
    private final java.util.Map<Long, Integer> tileRevisions = new java.util.HashMap<>();
    private final java.util.Set<Long> occupiedTiles = new java.util.HashSet<>();
    public boolean hasTile(int x, int z) { return occupiedTiles.contains(AtlasMapData.key(x, z)); }
    public TerrainSurvey tileSnapshot(int tx,int tz){
        TerrainSurvey copy=new TerrainSurvey();
        for(int z=tz*32-10;z<=tz*32+42;z++)for(int x=tx*32-10;x<=tx*32+42;x++){
            long key=AtlasMapData.key(x,z);
            if(samples.containsKey(key))copy.samples.put(key,samples.get(key));
            if(structures.containsKey(key))copy.structures.put(key,structures.get(key));
        }
        return copy;
    }
    public TerrainSurvey filtered(java.util.function.BiPredicate<Double,Double> allowed){
        return selectCells((x,z)->coversCell(allowed,x,z));
    }
    static boolean coversCell(java.util.function.BiPredicate<Double,Double> allowed,int x,int z){
        return allowed.test(x*4.0,z*4.0)&&allowed.test(x*4.0+4,z*4.0+4)
                &&allowed.test(x*4.0+4,z*4.0)&&allowed.test(x*4.0,z*4.0+4)
                &&allowed.test(x*4.0+2,z*4.0+2);
    }
    TerrainSurvey selectCells(java.util.function.BiPredicate<Integer,Integer> keep){
        TerrainSurvey copy=new TerrainSurvey();
        for(var e:samples.long2IntEntrySet()){
            int x=AtlasMapData.keyX(e.getLongKey()),z=AtlasMapData.keyZ(e.getLongKey());
            if(!keep.test(x,z))continue;
            copy.samples.put(e.getLongKey(),e.getIntValue());
            var detail = relief.get(e.getLongKey());
            if (detail != null) copy.relief.put(e.getLongKey(), detail);
            var scene=scenes.get(e.getLongKey());
            if(scene!=null)copy.scenes.put(e.getLongKey(),scene);
            var columns=ground.get(e.getLongKey());
            if(columns!=null)copy.ground.put(e.getLongKey(),columns);
            if(structures.containsKey(e.getLongKey()))copy.structures.put(e.getLongKey(),structures.get(e.getLongKey()));
            copy.occupiedTiles.add(AtlasMapData.key(Math.floorDiv(x,32),Math.floorDiv(z,32)));
        }
        return copy;
    }
    public int tileRevision(int tx, int tz) { return tileRevisions.getOrDefault(AtlasMapData.key(tx, tz), 0); }
    public boolean has(int x, int z) { return samples.containsKey(AtlasMapData.key(x, z)); }
    public int get(int x, int z) { return samples.get(AtlasMapData.key(x, z)); }
    public int size() { return samples.size(); }
    /** 与哈希表容量/插入顺序无关，供展示图校验底图版本。 */
    public String fingerprint(){
        try{
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            long[] keys=samples.keySet().toLongArray();java.util.Arrays.sort(keys);
            java.nio.ByteBuffer buffer=java.nio.ByteBuffer.allocate(16);
            for(long key:keys){buffer.clear();buffer.putLong(key).putInt(samples.get(key)).putInt(structures.get(key));digest.update(buffer.array());}
            return java.util.HexFormat.of().formatHex(digest.digest());
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    /** 作者局部发布只能更新覆盖到的采样，不能抹掉服务端准备好的其余范围。 */
    public void mergeFrom(TerrainSurvey incoming){
        for(var e:incoming.samples.long2IntEntrySet()){
            int x=AtlasMapData.keyX(e.getLongKey()),z=AtlasMapData.keyZ(e.getLongKey());
            putSample(x,z,e.getIntValue());
            putScene(x,z,incoming.scenes.get(e.getLongKey()));
            putGround(x,z,incoming.ground.get(e.getLongKey()));
            putRelief(x, z, incoming.relief.get(e.getLongKey()));
        }
        for(var e:incoming.structures.long2IntEntrySet())putStructure(AtlasMapData.keyX(e.getLongKey()),AtlasMapData.keyZ(e.getLongKey()),e.getIntValue());
    }
    /** 只清除世界高度范围外的异常地形样本，不涉及路标和作者数据。 */
    public int removeInvalidHeights(int minHeight, int maxHeight) {
        int before = samples.size();
        var entries = samples.long2IntEntrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            int h = height(entry.getIntValue());
            if (h < minHeight || h >= maxHeight) {
                relief.remove(entry.getLongKey());
                scenes.remove(entry.getLongKey());
                ground.remove(entry.getLongKey());
                entries.remove();
            }
        }
        return before - samples.size();
    }
    public static int height(int sample) { return (short) sample; }
    public static int kind(int sample) { return (sample >>> 16) & 255; }
    // Store local precipitation at the sampled surface in two unused bits per 4x4 cell.
    public static final int UNSURVEYED=0, RAIN=1, SNOWFALL=2, DRY=3;
    public static int precipitation(int sample){return sample>>>24&3;}
    public void setPrecipitation(int x,int z,int precipitation){
        long key=AtlasMapData.key(x,z);
        if(samples.containsKey(key))samples.put(key,(samples.get(key)&0xffffff)|((precipitation&3)<<24));
    }
    public void put(int x, int z, int height, int kind) {
        putSample(x,z,(kind << 16) | (height & 65535));
    }
    private void putSample(int x,int z,int sample){
        occupiedTiles.add(AtlasMapData.key(Math.floorDiv(x, 32), Math.floorDiv(z, 32)));
        samples.put(AtlasMapData.key(x, z), sample);
        // 平滑会访问相邻两格，边界修改也须使邻图块失效。
        for (int tz = Math.floorDiv(z - 2, 32); tz <= Math.floorDiv(z + 2, 32); tz++)
            for (int tx = Math.floorDiv(x - 2, 32); tx <= Math.floorDiv(x + 2, 32); tx++)
                tileRevisions.merge(AtlasMapData.key(tx, tz), 1, Integer::sum);
    }
    public boolean hasChunk(int chunkX, int chunkZ) {
        for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++) {
            if (!has(chunkX * 4 + x, chunkZ * 4 + z)) return false;
        }
        return true;
    }
    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        long[] keys = samples.keySet().toLongArray();
        if(!ground.isEmpty()||hasScene())Arrays.sort(keys);
        int[] values = new int[keys.length];
        for(int i=0;i<keys.length;i++)values[i]=samples.get(keys[i]);
        tag.putInt("version", 1);
        tag.putLongArray("keys", keys);
        tag.putIntArray("values", values);
        // Spatial ordering keeps neighboring materials within the compression window.
        long[] buildingKeys=structures.keySet().toLongArray();
        Arrays.sort(buildingKeys);
        int[] masks=new int[buildingKeys.length];
        for(int i=0;i<buildingKeys.length;i++)masks[i]=structures.get(buildingKeys[i]);
        tag.putLongArray("buildingKeys",buildingKeys);
        tag.putIntArray("buildingMasks",masks);
        if(hasScene())tag.putByteArray("sceneRelief",saveScene(keys));
        if(!ground.isEmpty())tag.putByteArray("groundRelief",saveGround(keys,values));
        if (!relief.isEmpty()) {
            long[] reliefKeys = relief.keySet().toLongArray();
            Arrays.sort(reliefKeys);
            int[] ends = new int[relief.size()];
            int[] runs = new int[relief.values().stream().mapToInt(value -> value.runs().length).sum()];
            boolean materialData = relief.values().stream().anyMatch(value -> value.materials() != null);
            byte[] materialIds = materialData ? new byte[runs.length * 2] : null;
            var palette = new IdentityHashMap<BlockState,Integer>();
            var materialTags = new ListTag();
            int entry = 0, offset = 0;
            for (long key : reliefKeys) {
                var value = relief.get(key);
                int[] cell = value.runs();
                System.arraycopy(cell, 0, runs, offset, cell.length);
                if (value.materials() != null) {
                    for (int j = 0; j < cell.length; j++) {
                        var state = value.material(j);
                        if(state==null)continue;
                        int id = palette.computeIfAbsent(state, material -> {
                            if(materialTags.size()==65535)return 0;
                            materialTags.add(NbtUtils.writeBlockState(material));
                            return materialTags.size();
                        });
                        int index=(offset+j)*2;
                        materialIds[index]=(byte)(id>>>8);
                        materialIds[index+1]=(byte)id;
                    }
                }
                offset += cell.length;
                ends[entry++] = offset;
            }
            tag.putLongArray("reliefKeys", reliefKeys);
            tag.putIntArray("reliefEnds", ends);
            tag.putIntArray("reliefRuns", runs);
            if(!materialTags.isEmpty()){
                saveMaterials(tag,materialTags,materialIds);
            }
        }
        return tag;
    }
    // Large projections contain millions of runs. Separate the two height bytes
    // from the column and material bits so neighbouring heights compress together.
    public static void packRuns(CompoundTag tag){
        int[] runs=tag.getIntArray("reliefRuns");
        int n=runs.length;
        if(n<16384)return;
        byte[] planes=new byte[Math.multiplyExact(n,4)];
        for(int i=0;i<n;i++){
            int r=runs[i];
            planes[i]=(byte)((r&15)|((r>>>24)&240));
            planes[i+n]=(byte)(r>>>4);
            planes[i+2*n]=(byte)(r>>>12);
            planes[i+3*n]=(byte)(r>>>20);
        }
        tag.remove("reliefRuns");
        tag.putByteArray("reliefPlanes",planes);
    }
    private static int[] readRuns(CompoundTag tag){
        if(!tag.contains("reliefPlanes"))return tag.getIntArray("reliefRuns");
        byte[] planes=tag.getByteArray("reliefPlanes");
        if((planes.length&3)!=0)throw new IllegalArgumentException("Invalid relief plane length");
        int n=planes.length/4;
        int[] runs=new int[n];
        for(int i=0;i<n;i++){
            runs[i]=(planes[i]&15)|((planes[i+n]&255)<<4)|((planes[i+2*n]&255)<<12)
                    |((planes[i+3*n]&255)<<20)|((planes[i]&240)<<24);
        }
        return runs;
    }
    public static void unpackRuns(CompoundTag tag){
        if(!tag.contains("reliefPlanes"))return;
        tag.putIntArray("reliefRuns",readRuns(tag));
        tag.remove("reliefPlanes");
    }
    // Keep small tiles and legacy two-byte IDs intact. On large maps, assign
    // the 254 most common states one byte. Zero means no state, 255 escapes a u16.
    private static void saveMaterials(CompoundTag tag,ListTag palette,byte[] ids){
        if(ids.length>=131072){
            int[] counts=new int[palette.size()+1];
            for(int i=0;i<ids.length;i+=2)counts[(ids[i]&255)<<8|ids[i+1]&255]++;
            Integer[] order=new Integer[palette.size()];
            for(int i=0;i<order.length;i++)order[i]=i+1;
            Arrays.sort(order,(x,y)->Integer.compare(counts[y],counts[x]));
            int size=ids.length/2;
            for(int i=254;i<order.length;i++)size+=2*counts[order[i]];
            if(size<ids.length){
                var sorted=new ListTag();
                int[] remap=new int[counts.length];
                for(int i=0;i<order.length;i++){
                    sorted.add(palette.get(order[i]-1));
                    remap[order[i]]=i+1;
                }
                byte[] packed=new byte[size];
                int offset=0;
                for(int i=0;i<ids.length;i+=2){
                    int id=remap[(ids[i]&255)<<8|ids[i+1]&255];
                    if(id>=255){
                        packed[offset++]=(byte)255;
                        packed[offset++]=(byte)(id>>>8);
                    }
                    packed[offset++]=(byte)id;
                }
                tag.put("reliefMaterials",sorted);
                tag.putByteArray("reliefPackedIds",packed);
                return;
            }
        }
        tag.put("reliefMaterials",palette);
        tag.putByteArray("reliefMaterialIds",ids);
    }

    private static byte[] loadMaterialIds(CompoundTag tag,int runs){
        if(!tag.contains("reliefPackedIds"))return tag.getByteArray("reliefMaterialIds");
        byte[] packed=tag.getByteArray("reliefPackedIds");
        if(packed.length<runs||packed.length>=2L*runs)return new byte[0];
        byte[] ids=new byte[runs*2];
        int offset=0;
        for(int i=0;i<ids.length;i+=2){
            if(offset>=packed.length)return new byte[0];
            int id=packed[offset++]&255;
            if(id==255){
                if(offset+2>packed.length)return new byte[0];
                ids[i]=packed[offset++];
                ids[i+1]=packed[offset++];
            }else ids[i+1]=(byte)id;
        }
        return offset==packed.length?ids:new byte[0];
    }

    public void load(CompoundTag tag) {
        samples.clear();
        structures.clear();
        relief.clear();
        ground.clear();
        scenes.clear();
        occupiedTiles.clear();
        tileRevisions.clear();
        if (tag.getInt("version") != 1) return;
        long[] keys = tag.getLongArray("keys");
        int[] values = tag.getIntArray("values");
        for (int i = 0; i < Math.min(keys.length, values.length); i++) {
            samples.put(keys[i], values[i]);
            occupiedTiles.add(AtlasMapData.key(Math.floorDiv(AtlasMapData.keyX(keys[i]),32),
                    Math.floorDiv(AtlasMapData.keyZ(keys[i]),32)));
        }
        if(keys.length==values.length)loadScene(keys,tag.getByteArray("sceneRelief"));
        loadGround(keys,values,tag.getByteArray("groundRelief"));
        long[] buildingKeys=tag.getLongArray("buildingKeys");
        int[] masks=tag.getIntArray("buildingMasks");
        for(int i=0;i<Math.min(buildingKeys.length,masks.length);i++)structures.put(buildingKeys[i],masks[i]&65535);
        long[] reliefKeys = tag.getLongArray("reliefKeys");
        int[] ends = tag.getIntArray("reliefEnds");
        int[] runs = readRuns(tag);
        if (reliefKeys.length != ends.length) return;
        var palette = tag.getList("reliefMaterials", Tag.TAG_COMPOUND);
        byte[] materialIds = loadMaterialIds(tag,runs.length);
        BlockState[] materials = null;
        if(!palette.isEmpty()&&palette.size()<=65535&&materialIds.length==(long)runs.length*2){
            materials = new BlockState[palette.size()+1];
            var blocks=BuiltInRegistries.BLOCK.asLookup();
            for(int i=0;i<palette.size();i++){
                var state=NbtUtils.readBlockState(blocks,palette.getCompound(i));
                if(!state.isAir())materials[i+1]=state;
            }
        }
        int offset = 0;
        for (int i = 0; i < ends.length; i++) {
            int end = ends[i];
            if (end <= offset || end > runs.length) break;
            if (samples.containsKey(reliefKeys[i])) {
                BlockState[] cellMaterials=null;
                if(materials!=null){
                    for(int j=offset;j<end;j++){
                        int id=(materialIds[j*2]&255)<<8 | materialIds[j*2+1]&255;
                        if(id==0||id>=materials.length||materials[id]==null)continue;
                        if(cellMaterials==null)cellMaterials=new BlockState[end-offset];
                        cellMaterials[j-offset]=materials[id];
                    }
                }
                relief.put(reliefKeys[i],new ReliefBlocks.Cell(Arrays.copyOfRange(runs,offset,end),cellMaterials));
            }
            offset = end;
        }
    }

    // Cell bitmap distinguishes old samples from measured open sky. Two 16-bit
    // masks store only non-default lights and canopy data, in separate streams.
    private byte[] saveScene(long[] keys){
        byte[] present=new byte[(keys.length+7)/8];
        var body=new ByteArrayOutputStream();
        for(int i=0;i<keys.length;i++){
            int[] columns=scenes.get(keys[i]);
            if(columns==null)continue;
            present[i>>3]|=(byte)(1<<(i&7));
            int light=0,canopy=0;
            for(int j=0;j<16;j++){
                if((columns[j]&255)!=0)light|=1<<j;
                if((columns[j]>>>8)!=0)canopy|=1<<j;
            }
            body.write(light);body.write(light>>>8);
            body.write(canopy);body.write(canopy>>>8);
            for(int v:columns)if((v&255)!=0)body.write(v);
            for(int v:columns)if((v>>>8)!=0){
                body.write(v>>>8);body.write(v>>>16);body.write(v>>>24);
            }
        }
        byte[] result=Arrays.copyOf(present,present.length+body.size());
        System.arraycopy(body.toByteArray(),0,result,present.length,body.size());
        return result;
    }

    private void loadScene(long[] keys,byte[] data){
        int offset=(keys.length+7)/8;
        if(data.length<offset)return;
        for(int i=0;i<keys.length;i++){
            if((data[i>>3]&(1<<(i&7)))==0)continue;
            if(offset+4>data.length){scenes.clear();return;}
            int light=(data[offset++]&255)|(data[offset++]&255)<<8;
            int canopy=(data[offset++]&255)|(data[offset++]&255)<<8;
            if(data.length-offset<Integer.bitCount(light)+3*Integer.bitCount(canopy)){scenes.clear();return;}
            int[] columns=new int[16];
            for(int j=0;j<16;j++)if((light&(1<<j))!=0)columns[j]=data[offset++]&255;
            for(int j=0;j<16;j++)if((canopy&(1<<j))!=0)
                columns[j]|=(data[offset++]&255)<<8|(data[offset++]&255)<<16|data[offset++]<<24;
            scenes.put(keys[i],columns);
        }
    }

    private byte[] saveGround(long[] keys,int[] values){
        byte[] present=new byte[(keys.length+7)/8];
        var body=new ByteArrayOutputStream(ground.size()*16);
        for(int i=0;i<keys.length;i++){
            int[] columns=ground.get(keys[i]);
            if(columns==null)continue;
            present[i>>3]|=(byte)(1<<(i&7));
            int previous=height(values[i]);
            for(int sample:columns){
                if(sample==ReliefGround.NONE){body.write(15);continue;}
                int y=ReliefGround.height(sample),style=ReliefGround.style(sample);
                int delta=y-previous;
                if(delta>=-7&&delta<=7)body.write((delta+7)<<4|style);
                else{
                    body.write(240|style);
                    body.write(y>>>8);
                    body.write(y);
                }
                previous=y;
            }
        }
        byte[] result=Arrays.copyOf(present,present.length+body.size());
        System.arraycopy(body.toByteArray(),0,result,present.length,body.size());
        return result;
    }

    private void loadGround(long[] keys,int[] values,byte[] data){
        int offset=(keys.length+7)/8;
        if(data.length<offset||keys.length!=values.length)return;
        for(int i=0;i<keys.length;i++){
            if((data[i>>3]&(1<<(i&7)))==0)continue;
            int[] columns=new int[16];
            int previous=height(values[i]);
            for(int j=0;j<columns.length;j++){
                if(offset>=data.length)return;
                int encoded=data[offset++]&255,style=encoded&15;
                if(style==15){columns[j]=ReliefGround.NONE;continue;}
                int delta=encoded>>>4;
                if(delta==15){
                    if(offset+2>data.length)return;
                    previous=(short)((data[offset++]&255)<<8|(data[offset++]&255));
                }else previous+=delta-7;
                columns[j]=ReliefGround.pack(previous,style);
            }
            ground.put(keys[i],columns);
        }
    }
}
