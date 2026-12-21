package com.biyi.atlas.client;

import com.biyi.atlas.map.ReliefBlocks;
import com.biyi.atlas.map.ReliefGround;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** CPU-only copy of the active resource pack's swatches and supported block outlines. */
final class InkBlockPalette {
    record Face(int average,int[] quadrants,int[] closeUp,int[] fine) {}
    record Material(Face top,Face south,List<AABB> outline) {}

    static BlockState ground(int style){
        return switch(style){
            case ReliefGround.GRASS, ReliefGround.FOREST -> Blocks.GRASS_BLOCK.defaultBlockState();
            case ReliefGround.SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
            case ReliefGround.SAND -> Blocks.SAND.defaultBlockState();
            case ReliefGround.ROCK -> Blocks.STONE.defaultBlockState();
            case ReliefGround.SOIL -> Blocks.DIRT.defaultBlockState();
            case ReliefGround.MYCELIUM -> Blocks.MYCELIUM.defaultBlockState();
            case ReliefGround.GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case ReliefGround.OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
            case ReliefGround.COAL -> Blocks.COAL_BLOCK.defaultBlockState();
            case ReliefGround.PATH -> Blocks.DIRT_PATH.defaultBlockState();
            case ReliefGround.FARMLAND -> Blocks.FARMLAND.defaultBlockState();
            default -> null;
        };
    }

    static BlockState leaves(int kind){
        return switch(kind){
            case 1 -> Blocks.SPRUCE_LEAVES.defaultBlockState();
            case 2 -> Blocks.BIRCH_LEAVES.defaultBlockState();
            case 3 -> Blocks.CHERRY_LEAVES.defaultBlockState();
            default -> Blocks.OAK_LEAVES.defaultBlockState();
        };
    }

    static Map<BlockState,Material> capture(Set<BlockState> states) {
        var texture=new ReferencePalette();
        var blockColors=Minecraft.getInstance().getBlockColors();
        var palette=new IdentityHashMap<BlockState,Material>();
        var materials=new java.util.ArrayList<>(states);
        for(int i=0;i<4;i++)materials.add(leaves(i));
        materials.add(Blocks.OAK_LOG.defaultBlockState());
        for(int i=0;i<=ReliefGround.FARMLAND;i++)if(ground(i)!=null)materials.add(ground(i));
        for(var state:materials){
            if(palette.containsKey(state))continue;
            int[] top=new int[64],south=new int[64];
            boolean foliage=state.is(BlockTags.LEAVES)&&!state.is(Blocks.CHERRY_LEAVES);
            int tint=foliage?blockColors.getColor(state,null,null,0):-1;
            for(int q=0;q<64;q++){
                top[q]=texture.reliefColor(state,Direction.UP,q,tint&0xffffff,-1,8);
                south[q]=texture.reliefColor(state,Direction.SOUTH,q,tint&0xffffff,-1,8);
            }
            List<AABB> outline=List.of();
            if(ReliefBlocks.hasInsetShape(state)){
                var shape=state.getShape(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
                if(!shape.equals(Shapes.block()))outline=shape.toAabbs();
            }
            palette.put(state,new Material(inkFace(top,1,foliage),inkFace(south,.84,foliage),outline));
        }
        return palette;
    }

    // Keep the atlas hue for natural terrain and borrow the resource pack's local contrast.
    static Material terrain(Map<BlockState,Material> palette,int style,int rgb){
        BlockState block=ground(style);
        var source=block==null?null:palette.get(block);
        if(source==null||style>=ReliefGround.MYCELIUM)return source;
        boolean grass=style==ReliefGround.GRASS||style==ReliefGround.FOREST;
        var dirt=palette.get(Blocks.DIRT.defaultBlockState());
        var side=grass&&dirt!=null?dirt.south():source.south();
        return new Material(grain(source.top(),rgb,1),grain(side,grass?0x907658:rgb,
                style==ReliefGround.SNOW?.68:.73),List.of());
    }

    private static Face grain(Face source,int rgb,double shade){
        if(source==null)return null;
        int mean=luma(source.average());
        int[] tinted=new int[source.fine().length];
        for(int i=0;i<tinted.length;i++){
            int change=(luma(source.fine()[i])-mean)*2/3;
            int r=Math.max(0,Math.min(255,(rgb>>16&255)+change));
            int g=Math.max(0,Math.min(255,(rgb>>8&255)+change));
            int b=Math.max(0,Math.min(255,(rgb&255)+change));
            tinted[i]=r<<16|g<<8|b;
        }
        return inkFace(tinted,shade,false);
    }

    private static int luma(int abgr){return ((abgr&255)*3+(abgr>>8&255)*6+(abgr>>16&255))/10;}

    private static Face inkFace(int[] rgb,double shade,boolean foliage){
        int[] pixels=new int[rgb.length];
        int r=0,g=0,b=0,n=0;
        for(int i=0;i<rgb.length;i++){
            if(rgb[i]<0)continue;
            int sample=InkReliefRaster.inkTexturePixel(rgb[i],shade,foliage);
            pixels[i]=sample;
            r+=sample&255;
            g+=sample>>>8&255;
            b+=sample>>>16&255;
            n++;
        }
        if(n==0)return null;
        int average=0xff000000|b/n<<16|g/n<<8|r/n;
        for(int i=0;i<pixels.length;i++)if(pixels[i]==0)pixels[i]=average;
        int[] closeUp=downsample(pixels,4);
        return new Face(average,downsample(closeUp,2),closeUp,pixels);
    }

    private static int[] downsample(int[] pixels,int width){
        int[] result=new int[width*width];
        int stride=width*2;
        for(int q=0;q<result.length;q++){
            int i=(q%width)*2+(q/width)*stride*2;
            int value=0xff000000;
            for(int shift=0;shift<=16;shift+=8){
                int sum=(pixels[i]>>>shift&255)+(pixels[i+1]>>>shift&255)
                        +(pixels[i+stride]>>>shift&255)+(pixels[i+stride+1]>>>shift&255);
                value|=(sum/4)<<shift;
            }
            result[q]=value;
        }
        return result;
    }
}
