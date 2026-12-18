package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.TerrainSurvey;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import java.util.List;

/** Rasterize a bounded region once, from back to front. UI and mesh share the same projection. */
final class ReliefSurface implements AutoCloseable {
    private static final int EMPTY = Integer.MIN_VALUE;
    private static final int[] COLORS = {0x82966a,0x56899a,0x507451,0xdfe6db,0xcbb789,0xb36840,0xb4a288};
    final int angle;
    final TerrainSurvey survey;
    final AtlasRegion area;
    final int originX,originZ,step,nx,nz,width;
    int height, highest, lowest = Integer.MAX_VALUE, count;
    private final int[] tops, colors;
    private final List<AtlasRegion> locked;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private int sampled, painted;
    private final boolean[] built;
    private int[] buildingPixels;
    private final java.util.IdentityHashMap<net.minecraft.world.level.block.Block,Boolean> materials=new java.util.IdentityHashMap<>();
    private int hitColumn;
    private final ReferencePalette palette=new ReferencePalette();
    private final ReliefChunkStrip chunks=new ReliefChunkStrip();
    private NativeImage image;
    ResourceLocation texture;

    ReliefSurface(AtlasRegion area, TerrainSurvey survey,int angle) {
        this.angle=angle;
        this.area=area; this.survey=survey;
        var bounds=area.bounds();
        originX=(int)Math.floor(bounds[0]); originZ=(int)Math.floor(bounds[1]);
        // Budget the projected texture itself. A long, narrow region can use a finer grid.
        int stride=1;
        double spanX=bounds[2]-originX, spanZ=bounds[3]-originZ;
        int maxTexture=Math.min(4096,com.mojang.blaze3d.systems.RenderSystem.maxSupportedTextureSize());
        int verticalRange=Minecraft.getInstance().level.getHeight();
        while(true){
            double diagonal=Math.ceil(spanX/stride)+Math.ceil(spanZ/stride);
            double w=(angle==0?4*Math.ceil(spanX/stride):2*diagonal)+5, h=(angle==0?2*Math.ceil(spanZ/stride):diagonal)+9+Math.ceil(2.0*verticalRange/stride);
            if(w<=maxTexture && h<=maxTexture && w*h<=8_000_000)break;
            stride++;
        }
        step=stride;
        nx=Math.max(1,(int)Math.ceil((bounds[2]-originX)/step));
        nz=Math.max(1,(int)Math.ceil((bounds[3]-originZ)/step));
        width=(angle==0?4*nx:2*(nx+nz))+5;
        tops=new int[nx*nz]; colors=new int[tops.length];
        built=new boolean[tops.length];
        java.util.Arrays.fill(tops,EMPTY);
        highest=EMPTY;
        locked=AtlasContent.get().regionsAt(area.dimension(),0).stream().filter(r ->
                !AtlasVisibility.regionVisible(r.id()) && (!r.isChild() || r.childLocksContent())).toList();
    }
    boolean visible(double x,double z) {
        if (!area.contains(x,z)) return false;
        for (var r:locked) if(r.contains(x,z)) return false;
        return true;
    }
    private void sample(int i) {
        int x=originX+(i%nx)*step+step/2, z=originZ+(i/nx)*step+step/2;
        if(!visible(x+.5,z+.5))return;
        var level=Minecraft.getInstance().level;
        var chunk=chunks.get(x,z);
        int y,color;
        if(chunk!=null) {
            y=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x&15,z&15);
            if(y<level.getMinBuildHeight())return;
            pos.set(x,y,z);
            var state=chunk.getBlockState(pos);
            var mapColor=state.getMapColor(level,pos);

            color=mapColor.col;
            if(mapColor==MapColor.WATER)color=0x51899f;
            else if(mapColor==MapColor.GRASS)color=0x799951;
            else if(state.is(net.minecraft.tags.BlockTags.LEAVES))color=0x517944;
        } else {
            int gx=Math.floorDiv(x,4),gz=Math.floorDiv(z,4);
            if(!survey.has(gx,gz))return;
            int value=survey.get(gx,gz),kind=TerrainSurvey.kind(value);
            y=TerrainSurvey.height(value);
            color=COLORS[survey.buildingAt(x,z)?TerrainSurvey.BUILDING:Math.min(kind,COLORS.length-1)];
        }
        tops[i]=y; colors[i]=color; highest=Math.max(highest,y); lowest=Math.min(lowest,y); count++;
    }
    double px(double x,double z){return gridX((x-originX)/step,(z-originZ)/step);}
    private double gridX(double x,double z){return 2+(angle==0?4*x:angle>0?2*(x-z+nz):2*(x+z));}
    private double depth(double x,double z){return angle==0?2*z:z+(angle>0?x:nx-1-x);}
    double py(double x,double y,double z){return depth((x-originX)/step,(z-originZ)/step)+2+2*(highest-y)/step;}
    private int drop(int i,int neighbor){
        return neighbor<0 || tops[neighbor]==EMPTY ? 3 :
                Math.max(0, (int)Math.round(2.0*(tops[i]-tops[neighbor])/step));
    }
    private static int rgba(int color,double shade) {
        int r=Math.min(255,(int)((color>>16&255)*shade)),g=Math.min(255,(int)((color>>8&255)*shade));
        int b=Math.min(255,(int)((color&255)*shade));
        return 0xff000000 | b<<16 | g<<8 | r;
    }
    private void paint(int i) {
        if(tops[i]==EMPTY)return;
        int x=i%nx,z=i/nx, sx=(int)gridX(x,z);
        int wx=originX+x*step+step/2,wz=originZ+z*step+step/2;
        var level=Minecraft.getInstance().level;
        var chunk=chunks.get(wx,wz);
        if(chunk!=null){
            var south=chunks.get(wx,wz+step);
            int sideX=wx+(angle<0?-step:step);
            var east=chunks.get(sideX,wz);
            for(int y=lowest;y<=tops[i];y++){
                pos.set(wx,y,wz);
                var state=chunk.getBlockState(pos);
                if(state.isAir())continue;
                var above=chunk.getBlockState(pos.set(wx,y+1,wz));
                boolean cap=!above.canOcclude() && !above.is(state.getBlock());
                boolean left=south==null || !south.getBlockState(pos.set(wx,y,wz+step)).canOcclude() && !south.getBlockState(pos).is(state.getBlock());
                boolean right=east==null || !east.getBlockState(pos.set(sideX,y,wz)).canOcclude() && !east.getBlockState(pos).is(state.getBlock());
                if(!cap&&!left&&!right)continue;
                pos.set(wx,y,wz);
                var base=state.getMapColor(level,pos);
                if(base==MapColor.NONE && state.getRenderShape()==net.minecraft.world.level.block.RenderShape.INVISIBLE)continue;
                boolean building=materials.computeIfAbsent(state.getBlock(),block ->
                        com.biyi.atlas.map.BuildingMaterials.matches(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getPath()));
                hitColumn=building?i+1:0;
                built[i]|=building;
                boolean water=base==MapColor.WATER;
                int waterColor=0x538c9e;
                if(water){
                    int depth=1;
                    while(depth<8 && !chunk.getFluidState(pos.set(wx,y-depth,wz)).isEmpty())depth++;
                    int biomeWater=chunk.getNoiseBiome(wx>>2,y>>2,wz>>2).value().getWaterColor();
                    waterColor=net.minecraft.util.FastColor.ARGB32.lerp(.25f,0xff538c9e,biomeWater|0xff000000);
                    waterColor=net.minecraft.util.FastColor.ARGB32.lerp(depth/20f,waterColor,0xff244551);
                }
                int tint=0xffffff;
                if(!water && (base==MapColor.GRASS || state.is(net.minecraft.tags.BlockTags.LEAVES))){
                    var biome=chunk.getNoiseBiome(wx>>2,y>>2,wz>>2).value();
                    tint=state.is(net.minecraft.tags.BlockTags.LEAVES)?biome.getFoliageColor():biome.getGrassColor(wx,wz);
                }
                int sy=(int)depth(x,z)+2+(int)Math.round(2.0*(highest-y)/step);
                // Neighbouring higher surfaces cast soft contact shadows along terrace edges.
                int riseX=x>0 && tops[i-1]!=EMPTY?Math.max(0,tops[i-1]-y):0;
                int riseZ=z>0 && tops[i-nx]!=EMPTY?Math.max(0,tops[i-nx]-y):0;
                double light=1-.035*Math.min(4,(riseX+riseZ)/(double)step);
                for(int j=0;j<4;j++){
                    int u=sx+j-2,v=sy+(angle!=0&&(j==0||j==3)?1:0);
                    if(cap){
                        int q=j==0?2:j==3?1:0;
                        int color=water?waterColor:palette.reliefColor(state,Direction.UP,q,tint,base.col);
                        pixel(u,v,rgba(color,light));
                    }
                    if(angle==0||j==1||j==2){
                        v++;
                        if(cap){
                            int color=water?waterColor:palette.reliefColor(state,Direction.UP,3,tint,base.col);
                            pixel(u,v,rgba(color,light));
                        }
                    }
                    boolean southFace=angle==0 || (angle>0?j<2:j>=2);
                    if(southFace?left:right){
                        Direction face=southFace?Direction.SOUTH:angle<0?Direction.WEST:Direction.EAST;
                        int color=water?waterColor:palette.reliefColor(state,face,j&1,tint,base.col);
                        double shade=southFace?.85:angle<0?.92:.68;
                        pixel(u,v+1,rgba(color,shade));
                        if(step==1){
                            color=water?waterColor:palette.reliefColor(state,face,2+(j&1),tint,base.col);
                            pixel(u,v+2,rgba(color,shade));
                        }
                    }
                }
            }
            return;
        }
        int sy=(int)depth(x,z)+2+(int)Math.round(2.0*(highest-tops[i])/step);
        int west=Math.min(3,drop(i,z+1<nz?i+nx:-1));
        int east=Math.min(3,drop(i,angle<0?(x>0?i-1:-1):(x+1<nx?i+1:-1)));
        int rgb=colors[i];
        built[i]=survey.buildingAt(wx,wz);
        hitColumn=built[i]?i+1:0;
        int slope=x==0 || tops[i-1]==EMPTY?0:tops[i]-tops[i-1];
        int top=rgba(rgb,1+Math.max(-.16,Math.min(.15,.045*slope/step)));
        for(int j=0;j<4;j++){
            int u=sx+j-2, v=sy+(angle!=0&&(j==0||j==3)?1:0);
            pixel(u,v,top);
            if(angle==0||j==1||j==2)pixel(u,++v,top);
            int bottom=Math.min(height-1,v+((angle==0||(angle>0?j<2:j>=2))?west:east));
            int side=rgba(rgb,j<2?.76:.57);
            while(v<bottom)pixel(u,++v,side);
        }
    }
    private void pixel(int x,int y,int rgba){
        image.setPixelRGBA(x,y,rgba);
        buildingPixels[y*width+x]=hitColumn;
    }
    int topAt(double x,double z){
        int ix=(int)Math.floor((x-originX)/step),iz=(int)Math.floor((z-originZ)/step);
        return ix<0||iz<0||ix>=nx||iz>=nz?EMPTY:tops[iz*nx+ix];
    }
    /** Grow only through contiguous construction columns under the picked building surface. */
    java.util.BitSet pickedBuilding(int x,int y){
        var result=new java.util.BitSet();
        if(buildingPixels==null||x<0||x>=width||y<0||y>=height)return result;
        int first=buildingPixels[y*width+x]-1;
        if(first<0)return result;
        var queue=new java.util.ArrayDeque<Integer>();queue.add(first);result.set(first);
        while(!queue.isEmpty()){
            int cell=queue.remove();
            for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
                int cx=cell%nx+direction.getStepX(),cz=cell/nx+direction.getStepZ();
                if(cx<0||cz<0||cx>=nx||cz>=nz)continue;
                int next=cz*nx+cx;
                if(built[next]&&!result.get(next)){result.set(next);queue.add(next);}
            }
        }
        return result;
    }
    boolean touches(java.util.BitSet footprint,BlockPos mark){
        if(footprint.isEmpty())return false;
        int ix=Math.floorDiv(mark.getX()-originX,step),iz=Math.floorDiv(mark.getZ()-originZ,step);
        for(int z=Math.max(0,iz-1);z<Math.min(nz,iz+2);z++)
            for(int x=Math.max(0,ix-1);x<Math.min(nx,ix+2);x++)
                if(footprint.get(z*nx+x))return true;
        return false;
    }
    void advance(){
        if(texture!=null)return;
        long deadline=System.nanoTime()+3_000_000;
        while(sampled<tops.length){
            if(sampled%nx==0 && !chunks.prepare(this,sampled/nx))return;
            sample(sampled++);
            if((sampled&63)==0 && System.nanoTime()>deadline)return;
        }
        if(count==0)return;
        if(image==null){
            lowest=Math.min(lowest,Minecraft.getInstance().level.getSeaLevel()-12);
            height=(angle==0?2*nz:nx+nz)+9+(int)Math.ceil(2.0*(highest-lowest)/step);
            image=new NativeImage(width,height,true);
            buildingPixels=new int[width*height];
        }
        while(painted<tops.length){
            if(painted%nx==0 && !chunks.prepare(this,painted/nx))return;
            int cell=painted++;
            paint(angle<0?cell-cell%nx+nx-1-cell%nx:cell);
            if((painted&15)==0 && System.nanoTime()>deadline)return;
        }
        var dynamic=new DynamicTexture(image);
        image=null;
        texture=Minecraft.getInstance().getTextureManager().register("atlas_relief",dynamic);
        chunks.clear();
    }
    boolean empty(){return sampled==tops.length && count==0;}
    int progress(){return (int)(50L*(sampled+painted)/tops.length);}
    @Override public void close(){
        chunks.clear();
        if(texture!=null)Minecraft.getInstance().getTextureManager().release(texture);
        if(image!=null)image.close();
    }
}
