package com.biyi.atlas.map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import java.util.function.ToIntFunction;

/** North-up, one block per column. Null means unknown or outside the requested footprint. */
public final class NativeSurfaceTile {
    public record Column(int topY, String topMaterial, int rgba, int groundY, String groundMaterial,
                         int kind, boolean canopy, boolean water, boolean building, int groundStyle,int scene) {
        int surfaceY(){return water||groundY==Integer.MIN_VALUE||kind==TerrainSurvey.LAVA?topY:groundY;}
    }
    public final int chunkX, chunkZ;
    private final Column[] columns;

    public boolean hasBuilding(int x, int z) {
        for (int dz = 0; dz < 4; dz++) for (int dx = 0; dx < 4; dx++) {
            var column = columns[(z + dz) * 16 + x + dx];
            if (column != null && column.building) return true;
        }
        return false;
    }

    public NativeSurfaceTile(int cx, int cz, Column[] columns) {
        if (columns.length != 256) throw new IllegalArgumentException("Expected 256 columns");
        chunkX = cx;
        chunkZ = cz;
        this.columns = columns.clone();
    }

    public Column at(int x, int z) {
        if (Math.floorDiv(x,16) != chunkX || Math.floorDiv(z,16) != chunkZ) return null;
        return columns[(z & 15)*16 + (x & 15)];
    }

    /** Inclusive band. The same reader serves the live client, draft tiles and local floor requests. */
    public static Column read(ChunkAccess chunk, int x, int z, int minY, int maxY) {
        return read(chunk,x,z,minY,maxY,null);
    }
    public static Column read(ChunkAccess chunk,int x,int z,int minY,int maxY,ToIntFunction<BlockPos> light) {
        return read(chunk,x,z,minY,maxY,light,true);
    }
    // Named maps persist only the projection. The native reference tiles also need IDs and RGBA.
    public static Column readTerrain(ChunkAccess chunk,int x,int z,ToIntFunction<BlockPos> light){
        return read(chunk,x,z,chunk.getMinBuildHeight(),chunk.getMaxBuildHeight()-1,light,false);
    }
    private static Column read(ChunkAccess chunk,int x,int z,int minY,int maxY,ToIntFunction<BlockPos> light,boolean reference){
        int height=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x&15,z&15);
        // A live client can receive block states before its height map is populated.
        int y=Math.min(maxY,height<chunk.getMinBuildHeight()?chunk.getMaxBuildHeight()-1:height);
        int bottom = Math.max(minY, chunk.getMinBuildHeight());
        var pos = new BlockPos.MutableBlockPos();
        BlockState top = null;
        int topY = 0, rgba = 0, leafDepth=0, logs=0;
        boolean layered=false;
        for (; y >= bottom; y--) {
            pos.set(x, y, z);
            var state = chunk.getBlockState(pos);
            if (state.isAir() || light!=null&&ReliefBlocks.groundCover(state)) continue;
            if (top == null) {
                var color = state.getMapColor(chunk, pos);
                if (color == MapColor.NONE) continue;
                top = state;
                topY = y;
                // A world-height based tone has the same value on both sides of chunk edges.
                var shade = Math.floorMod(Math.floorDiv(y, 4), 2) == 0
                        ? MapColor.Brightness.NORMAL : MapColor.Brightness.HIGH;
                if(reference)rgba = color.calculateRGBColor(shade);
            }
            if(state.is(BlockTags.LEAVES)){
                if(topY-y==leafDepth)leafDepth++;
                else layered=true;
            }
            if(state.is(BlockTags.LOGS)){
                if(topY-y==leafDepth+logs)logs++;
                else layered=true;
            }
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) && !SurfaceSurvey.isBuilding(state)
                    || !state.getFluidState().isEmpty() && !state.blocksMotion()) continue;
            boolean water = !top.blocksMotion() && top.getFluidState().is(FluidTags.WATER);
            int kind = water ? TerrainSurvey.WATER : !top.blocksMotion() && top.getFluidState().is(FluidTags.LAVA)
                    ? TerrainSurvey.LAVA : SurfaceSurvey.kind(state, chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2), pos);
            int style=kind==TerrainSurvey.WATER||kind==TerrainSurvey.LAVA?ReliefGround.fallback(kind):
                    ReliefGround.style(state,state.getMapColor(chunk,pos),kind);
            // Record only uninterrupted logs that actually join the ground to this crown.
            boolean trunk=logs>0&&topY-y==logs+leafDepth&&topY-y<=255&&leafDepth<=15;
            int scene=scene(chunk,pos,light,top,topY,state,y,leafDepth,trunk,water||kind==TerrainSurvey.LAVA);
            if((layered||leafDepth>15||logs>0&&!trunk)&&light!=null)scene=ReliefScene.withLayers(scene);
            return new Column(topY, reference?id(top):"", rgba, y, reference?id(state):"", kind,
                    top.is(BlockTags.LEAVES), water, SurfaceSurvey.isBuilding(top) || top!=state&&SurfaceSurvey.isBuilding(state),
                    style,scene);
        }
        if (top == null) return null;
        int kind=!top.blocksMotion() && top.getFluidState().is(FluidTags.WATER)?TerrainSurvey.WATER:
                !top.blocksMotion() && top.getFluidState().is(FluidTags.LAVA)?TerrainSurvey.LAVA:TerrainSurvey.LAND;
        return new Column(topY, reference?id(top):"", rgba, Integer.MIN_VALUE, "", kind,
                top.is(BlockTags.LEAVES), !top.blocksMotion() && top.getFluidState().is(FluidTags.WATER), SurfaceSurvey.isBuilding(top),
                ReliefGround.fallback(kind),scene(chunk,pos,light,top,topY,top,topY,0,false,true));
    }

    private static int scene(ChunkAccess chunk,BlockPos.MutableBlockPos pos,ToIntFunction<BlockPos> light,
                             BlockState top,int topY,BlockState ground,int groundY,int leaves,boolean trunk,boolean fluid){
        if(light==null)return ReliefScene.UNKNOWN;
        int topLight=lightAbove(chunk,pos,light,top,topY);
        int groundLight=fluid||groundY==topY?topLight:lightAbove(chunk,pos,light,ground,groundY);
        int rise=leaves>0||trunk?Math.max(0,topY-groundY):0;
        int kind=top.is(net.minecraft.world.level.block.Blocks.SPRUCE_LEAVES)?1:
                top.is(net.minecraft.world.level.block.Blocks.BIRCH_LEAVES)?2:
                top.is(net.minecraft.world.level.block.Blocks.CHERRY_LEAVES)?3:0;
        // With no canopy the same nibble describes the measured fluid column or
        // the material directly under a thin snow layer, never an inferred cliff.
        int depth=rise>0?leaves:0;
        if(fluid&&groundY<topY){
            depth=Math.min(15,topY-groundY);
        }else if(top.is(net.minecraft.world.level.block.Blocks.SNOW)&&topY>chunk.getMinBuildHeight()){
            var under=chunk.getBlockState(pos.setY(topY-1));
            if(under.getMapColor(chunk,pos)==MapColor.STONE)depth=ReliefGround.ROCK;
            else if(under.getMapColor(chunk,pos)==MapColor.DIRT)depth=ReliefGround.SOIL;
        }
        int scene=ReliefScene.pack(groundLight,topLight,rise,depth,kind);
        return trunk?ReliefScene.withTrunk(scene):scene;
    }

    private static int lightAbove(ChunkAccess chunk,BlockPos.MutableBlockPos pos,ToIntFunction<BlockPos> light,
                                  BlockState state,int y){
        int emission=state.getLightEmission(chunk,pos.setY(y));
        int lightAbove=light.applyAsInt(pos.setY(y+1));
        return (lightAbove&240)|Math.max(emission,lightAbove&15);
    }

    private static String id(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    public static NativeSurfaceTile load(CompoundTag tag) {
        if(tag.getInt("version")!=1) throw new IllegalArgumentException("Unsupported native tile version");
        Column[] cells=new Column[256];
        var list=tag.getList("columns",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(list.size()>256)throw new IllegalArgumentException("Invalid column count");
        for(int n=0;n<list.size();n++){
            var t=list.getCompound(n);
            int i=t.getInt("index");
            if(i<0||i>=256||cells[i]!=null)throw new IllegalArgumentException("Invalid column index");
            cells[i]=new Column(t.getInt("topY"),t.getString("top"),t.getInt("rgba"),t.getInt("groundY"),
                    t.getString("ground"),t.getInt("kind"),t.getBoolean("canopy"),t.getBoolean("water"),t.getBoolean("building"),
                    t.contains("groundStyle")?t.getInt("groundStyle"):ReliefGround.fallback(t.getInt("kind")),
                    t.contains("scene")?t.getInt("scene"):ReliefScene.UNKNOWN);
        }
        return new NativeSurfaceTile(tag.getInt("chunkX"),tag.getInt("chunkZ"),cells);
    }

    public TerrainSurvey terrain() {
        var result = new TerrainSurvey();
        for (int z=0; z<16; z+=4) for (int x=0; x<16; x+=4) {
            int gx=chunkX*4+x/4, gz=chunkZ*4+z/4;
            Column c=columns[z*16+x];
            if (c != null) result.put(gx,gz,c.surfaceY(),c.kind);
            int mask=0;
            boolean complete=true;
            int[] fine=new int[16];
            int[] scene=new int[16];
            boolean hasScene=false;
            for (int dz=0;dz<4;dz++) for (int dx=0;dx<4;dx++) {
                var cell=columns[(z+dz)*16+x+dx];
                int column=dz*4+dx;
                fine[column]=cell==null?ReliefGround.NONE:ReliefGround.pack(cell.surfaceY(),cell.groundStyle);
                scene[column]=cell==null?ReliefScene.UNKNOWN:cell.scene;
                hasScene|=scene[column]!=ReliefScene.UNKNOWN;
                if (cell==null) complete=false;
                else if (cell.building) mask |= 1 << column;
            }
            if (complete) result.putStructure(gx,gz,mask);
            if (c!=null)result.putGround(gx,gz,fine);
            if(c!=null&&hasScene)result.putScene(gx,gz,scene);
        }
        return result;
    }

    /** Sparse v1 draft payload with the completed projection. */
    public CompoundTag save(TerrainSurvey projection) {
        var tag = new CompoundTag();
        tag.putInt("version",1);
        tag.putInt("chunkX",chunkX);
        tag.putInt("chunkZ",chunkZ);
        var cells = new ListTag();
        for (int i=0;i<256;i++) {
            var c=columns[i];
            if (c==null) continue;
            var t=new CompoundTag();
            t.putInt("index",i);
            t.putInt("topY",c.topY);
            t.putString("top",c.topMaterial);
            t.putInt("rgba",c.rgba);
            t.putInt("groundY",c.groundY);
            t.putString("ground",c.groundMaterial);
            t.putInt("kind",c.kind);
            t.putBoolean("canopy",c.canopy);
            t.putBoolean("water",c.water);
            t.putBoolean("building",c.building);
            t.putInt("groundStyle",c.groundStyle);
            if(c.scene!=ReliefScene.UNKNOWN)t.putInt("scene",c.scene);
            cells.add(t);
        }
        tag.put("columns",cells);
        tag.put("terrain",projection.save());
        return tag;
    }
}
