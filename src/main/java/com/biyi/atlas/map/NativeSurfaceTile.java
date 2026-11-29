package com.biyi.atlas.map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** North-up, one block per column. Null means unknown or outside the requested footprint. */
public final class NativeSurfaceTile {
    public record Column(int topY, String topMaterial, int rgba, int groundY, String groundMaterial,
                         int kind, boolean canopy, boolean water, boolean building) {}
    public final int chunkX, chunkZ;
    private final Column[] columns;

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
        int y = Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15));
        int bottom = Math.max(minY, chunk.getMinBuildHeight());
        var pos = new BlockPos.MutableBlockPos();
        BlockState top = null;
        int topY = 0, rgba = 0;
        for (; y >= bottom; y--) {
            pos.set(x, y, z);
            var state = chunk.getBlockState(pos);
            if (state.isAir()) continue;
            if (top == null) {
                var color = state.getMapColor(chunk, pos);
                if (color == MapColor.NONE) continue;
                top = state;
                topY = y;
                // A world-height based tone has the same value on both sides of chunk edges.
                var shade = Math.floorMod(Math.floorDiv(y, 4), 2) == 0
                        ? MapColor.Brightness.NORMAL : MapColor.Brightness.HIGH;
                rgba = color.calculateRGBColor(shade);
            }
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) && !SurfaceSurvey.isBuilding(state)
                    || !state.getFluidState().isEmpty() && !state.blocksMotion()) continue;
            Holder<Biome> biome = chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2);
            boolean water = top.getFluidState().is(FluidTags.WATER);
            int kind = water ? TerrainSurvey.WATER : top.getFluidState().is(FluidTags.LAVA)
                    ? TerrainSurvey.LAVA : SurfaceSurvey.kind(state, biome, pos);
            return new Column(topY, id(top), rgba, y, id(state), kind,
                    top.is(BlockTags.LEAVES), water, SurfaceSurvey.isBuilding(top) || SurfaceSurvey.isBuilding(state));
        }
        if (top == null) return null;
        return new Column(topY, id(top), rgba, Integer.MIN_VALUE, "", top.getFluidState().is(FluidTags.WATER)
                ? TerrainSurvey.WATER : top.getFluidState().is(FluidTags.LAVA) ? TerrainSurvey.LAVA : TerrainSurvey.LAND,
                top.is(BlockTags.LEAVES), top.getFluidState().is(FluidTags.WATER), SurfaceSurvey.isBuilding(top));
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
                    t.getString("ground"),t.getInt("kind"),t.getBoolean("canopy"),t.getBoolean("water"),t.getBoolean("building"));
        }
        return new NativeSurfaceTile(tag.getInt("chunkX"),tag.getInt("chunkZ"),cells);
    }

    public TerrainSurvey terrain() {
        var result = new TerrainSurvey();
        for (int z=0; z<16; z+=4) for (int x=0; x<16; x+=4) {
            int gx=chunkX*4+x/4, gz=chunkZ*4+z/4;
            Column c=columns[z*16+x];
            if (c != null) result.put(gx,gz,c.water || c.groundY == Integer.MIN_VALUE || c.kind == TerrainSurvey.LAVA
                    ? c.topY : c.groundY,c.kind);
            int mask=0;
            boolean complete=true;
            for (int dz=0;dz<4;dz++) for (int dx=0;dx<4;dx++) {
                var cell=columns[(z+dz)*16+x+dx];
                if (cell==null) complete=false;
                else if (cell.building) mask |= 1 << (dz*4+dx);
            }
            if (complete) result.putStructure(gx,gz,mask);
        }
        return result;
    }

    /** Sparse v1 draft payload. The ordinary fallback survey keeps its original v1 NBT schema. */
    public CompoundTag save() {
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
            cells.add(t);
        }
        tag.put("columns",cells);
        tag.put("terrain",terrain().save());
        return tag;
    }
}
