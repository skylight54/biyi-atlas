package com.biyi.atlas.map;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Map-color runs in a four-block cell, ordered by column and increasing Y. */
public final class ReliefBlocks {
    private ReliefBlocks() {}

    /** Immutable sampling result. Old surveys have the runs but no material palette. */
    public record Cell(int[] runs, BlockState[] materials) {
        public BlockState material(int index) { return materials == null ? null : materials[index]; }
    }

    public static int column(int run) { return run & 15; }
    public static int bottom(int run) { return (short)(run >>> 4); }
    public static int top(int run) { return bottom(run) + ((run >>> 20) & 63) + 1; }
    public static int rgb(int run) { return MapColor.byId(run >>> 26).col; }

    private static int pack(int column, int bottom, int length, int color) {
        return column | (bottom & 65535) << 4 | (length - 1) << 20 | color << 26;
    }

    public static final class Sampler {
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private final int[] heights = new int[256];
        private final boolean[] buildings = new boolean[16];
        private final boolean[] crops = new boolean[16];
        private final boolean[] overhangs = new boolean[16];
        private final boolean[] bareStone = new boolean[16];
        private final int minSurface;
        private final int foundation;
        private final int seaLevel;

        public Sampler(ChunkAccess chunk,int seaLevel) {
            this.seaLevel=seaLevel;
            int lowest = chunk.getMaxBuildHeight();
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                heights[z * 16 + x] = y;
                if (y >= chunk.getMinBuildHeight()) lowest = Math.min(lowest, y);
                int cell = (z >> 2) * 4 + (x >> 2);
                pos.set(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
                var state = chunk.getBlockState(pos);
                crops[cell]|=state.getBlock() instanceof CropBlock;
                // Builders also use coloured blocks for hanging crowns. Don't extrude
                // these blocks as terrain or mark them as player-facing buildings.
                overhangs[cell]|=state.is(Blocks.NETHER_WART_BLOCK)||state.is(Blocks.WARPED_WART_BLOCK)
                        ||state.is(Blocks.RED_MUSHROOM_BLOCK)||state.is(Blocks.BROWN_MUSHROOM_BLOCK)
                        ||state.is(Blocks.MUSHROOM_STEM)||state.is(Blocks.VINE);
                if(!overhangs[cell]&&!state.isAir()&&state.blocksMotion()&&!state.is(BlockTags.LEAVES)
                        &&!state.is(BlockTags.LOGS)&&!state.is(BlockTags.DIRT)&&!state.is(BlockTags.SAND)
                        &&!bareStone(chunk,state,pos)&&state.getFluidState().isEmpty()){
                    // Detect suspended strips even when the material is not a building tag.
                    // Stop at a natural support instead of treating caves as overhangs.
                    for(int dy=1;dy<=12&&y-dy>=chunk.getMinBuildHeight();dy++){
                        var below=chunk.getBlockState(pos.setY(y-dy));
                        if(below.isAir()||below.is(BlockTags.LEAVES)){
                            overhangs[cell]=true;
                            break;
                        }
                        if(below.is(BlockTags.DIRT)||below.is(BlockTags.SAND)||bareStone(chunk,below,pos)
                                ||!below.getFluidState().isEmpty())break;
                    }
                    pos.setY(y);
                }
                if(state.is(net.minecraft.world.level.block.Blocks.SNOW)){
                    pos.move(0,-1,0);
                    bareStone[cell]|=bareStone(chunk,chunk.getBlockState(pos),pos);
                    pos.move(0,1,0);
                }else bareStone[cell]|=bareStone(chunk,state,pos);
                if (!buildings[cell]) buildings[cell] = buildingUnderCover(chunk, pos, state);
            }
            minSurface = lowest;
            foundation = findFoundation(chunk,lowest);
        }

        private int findFoundation(ChunkAccess chunk,int lowest){
            int floor=lowest-3;
            if(lowest<=seaLevel+12||lowest>=chunk.getMaxBuildHeight())return floor;
            // Tall covered structures can hide the ground in every height-map column.
            for(int z=1;z<16;z+=4)for(int x=1;x<16;x+=4){
                int air=0;
                int minY=Math.max(chunk.getMinBuildHeight(),lowest-96);
                for(int y=lowest-1;y>=minY;y--){
                    pos.set(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z);
                    var state=chunk.getBlockState(pos);
                    if(state.isAir()){
                        air++;
                    }else{
                        if(air>=5)floor=Math.min(floor,y-2);
                        air=0;
                    }
                    if(y<lowest-14&&air==0)break;
                }
            }
            return floor;
        }

        private static boolean buildingUnderCover(ChunkAccess chunk, BlockPos.MutableBlockPos pos, BlockState state) {
            for (int depth = 0; depth < 5; depth++) {
                if (architectural(state)) return true;
                if (!state.isAir() && state.blocksMotion() && !state.is(BlockTags.LEAVES)) return false;
                pos.move(0, -1, 0);
                if (pos.getY() < chunk.getMinBuildHeight()) return false;
                state = chunk.getBlockState(pos);
            }
            return false;
        }

        private static boolean architectural(BlockState state) {
            if (state.getRenderShape() == RenderShape.INVISIBLE || state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) return false;
            if (state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.WALLS)
                    || state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS) || state.is(BlockTags.WOOL)
                    || SurfaceSurvey.isBuilding(state)) return true;
            String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            return name.equals("cobblestone") || name.equals("mossy_cobblestone") || name.endsWith("_pillar")
                    || name.endsWith("_tiles") || name.endsWith("_shingles") || name.contains("glazed_terracotta");
        }

        private static boolean bareStone(ChunkAccess chunk,BlockState state,BlockPos pos){
            return state.getMapColor(chunk,pos)==MapColor.STONE||state.is(BlockTags.BASE_STONE_OVERWORLD);
        }

        private boolean neighborBuilding(int x, int z) {
            for (int nz = Math.max(0,z-1); nz <= Math.min(3,z+1); nz++) {
                for (int nx = Math.max(0,x-1); nx <= Math.min(3,x+1); nx++)
                    if (buildings[nz * 4 + nx]) return true;
            }
            return false;
        }

        /**
         * Preserve the shape of construction materials and bare stone surfaces. Ordinary
         * grass, water and forest cells keep the lighter terrain representation.
         * Bounds stay within the source chunk, including during offline region preparation.
         */
        public Cell sample(ChunkAccess chunk,int gx,int gz,NativeSurfaceTile tile){
            return sample(chunk,gx,gz,tile.hasBuilding((gx&3)*4,(gz&3)*4),tile);
        }

        public Cell sample(ChunkAccess chunk,int gx,int gz,boolean building){
            return sample(chunk,gx,gz,building,null);
        }

        private Cell sample(ChunkAccess chunk,int gx,int gz,boolean building,NativeSurfaceTile tile) {
            int x0 = gx * TerrainSurvey.SPACING, z0 = gz * TerrainSurvey.SPACING;
            int cellX=gx&3, cellZ=gz&3;
            int cell=cellZ*4+cellX;
            boolean known=building||bareStone[cell]||buildings[cell]||overhangs[cell]||crops[cell];
            int minY = chunk.getMinBuildHeight(), high = minY;
            for (int i = 0; i < 16; i++) {
                int x = x0 + (i & 3), z = z0 + (i >> 2);
                int y = heights[(z & 15) * 16 + (x & 15)];
                high = Math.max(high, y);
            }
            boolean sparse=!known&&(!neighborBuilding(cellX,cellZ)||high<minSurface+5);
            if(sparse&&tile==null)return null;

            int bottom = Math.max(minY, Math.min(foundation, Math.max(seaLevel-6,high-64)));
            var runs = new IntArrayList();
            var materials = new java.util.ArrayList<BlockState>();
            for (int i = 0; i < 16; i++) {
                int x = x0 + (i & 3), z = z0 + (i >> 2);
                int ceiling = heights[(z & 15) * 16 + (x & 15)];
                int low=bottom;
                if(tile!=null){
                    var column=tile.at(x,z);
                    if(column==null)continue;
                    // Only discontinuous leaf/log columns pay for a separate run list.
                    // The ground and the other 15 columns keep their compact representation.
                    if(ReliefScene.layered(column.scene())&&column.groundY()!=Integer.MIN_VALUE){
                        int startY=column.groundY()+1;
                        low=sparse?startY:Math.min(low,startY);
                    }else if(sparse)continue;
                }
                // A whole chunk may lie under a high dome. A short search below the
                // lowest roof then misses both the shaft and the land seen through it.
                if((overhangs[cell]||(building||buildings[cell])&&high>seaLevel+64)&&low>seaLevel+2){
                    int limit=Math.max(minY,seaLevel-2);
                    while(low>limit){
                        pos.set(x,low,z);
                        var block=chunk.getBlockState(pos);
                        if(block.is(BlockTags.DIRT)||block.is(BlockTags.BASE_STONE_OVERWORLD)
                                ||block.is(BlockTags.SAND)||block.is(net.minecraft.world.level.block.Blocks.WATER))break;
                        low--;
                    }
                }
                int start = low, last = MapColor.NONE.id;
                BlockState previous = null;
                for (int y = low; y <= ceiling; y++) {
                    pos.set(x, y, z);
                    var state = chunk.getBlockState(pos);
                    int color = state.isAir()||groundCover(state) ? MapColor.NONE.id : state.getMapColor(chunk, pos).id;
                    if (color == MapColor.NONE.id && architectural(state)) color = MapColor.STONE.id;
                    BlockState material = color == MapColor.NONE.id ? null : state;
                    if (material != null && (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock
                            || state.is(BlockTags.LEAVES)))
                        material = state.getBlock().defaultBlockState();
                    if (color == last && material == previous && y - start < 64 && !hasInsetShape(material)) continue;
                    if (previous != null) {
                        runs.add(pack(i, start, y - start, last));
                        materials.add(previous);
                    }
                    start = y;
                    last = color;
                    previous = material;
                }
                if (previous != null) {
                    runs.add(pack(i, start, ceiling + 1 - start, last));
                    materials.add(previous);
                }
            }
            return runs.isEmpty() ? null : new Cell(runs.toIntArray(),materials.toArray(BlockState[]::new));
        }
    }

    // Thin ground cover cannot be represented as a full, opaque cube.
    static boolean groundCover(BlockState state){
        return state.is(Blocks.GRASS)||state.is(Blocks.TALL_GRASS)||state.is(Blocks.FERN)
                ||state.is(Blocks.LARGE_FERN)||state.is(Blocks.BROWN_MUSHROOM)
                ||state.is(Blocks.RED_MUSHROOM)||state.is(BlockTags.SMALL_FLOWERS);
    }

    public static boolean hasInsetShape(BlockState state) {
        if(state==null)return false;
        var block=state.getBlock();
        return block instanceof CropBlock || block instanceof net.minecraft.world.level.block.SlabBlock
                || block instanceof net.minecraft.world.level.block.StairBlock
                || block instanceof net.minecraft.world.level.block.CrossCollisionBlock
                || block instanceof net.minecraft.world.level.block.WallBlock
                || block instanceof net.minecraft.world.level.block.FenceGateBlock
                || block instanceof net.minecraft.world.level.block.TrapDoorBlock
                || block instanceof net.minecraft.world.level.block.DoorBlock;
    }
}
