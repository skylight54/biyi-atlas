package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.map.TerrainSurvey;
import com.biyi.atlas.map.ReliefGround;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;

import java.util.Arrays;
import java.util.List;

/** The colour texture is opaque. Its spare alpha byte identifies the frontmost region. */
final class InkFrontiers {
    static final int LAND=255, ALL=0, NONE=-1;
    record Box(int x,int y,int width,int height){}
    private final List<AtlasRegion> regions;
    private final int[] left=new int[256],right=new int[256],north=new int[256],south=new int[256];
    InkFrontiers(List<AtlasRegion> regions){
        this.regions=regions;
        Arrays.fill(left,Integer.MAX_VALUE);
        Arrays.fill(north,Integer.MAX_VALUE);
    }
    int code(AtlasRegion region){
        if(region==null)return NONE;
        if(!region.isChild())return ALL;
        for(int i=0;i<regions.size();i++)if(regions.get(i).id().equals(region.id()))return i+1;
        return NONE;
    }
    void include(int id,int x,int y){
        left[id]=Math.min(left[id],x);right[id]=Math.max(right[id],x);
        north[id]=Math.min(north[id],y);south[id]=Math.max(south[id],y);
    }
    boolean missing(AtlasRegion region){
        int id=code(region);
        return id>0&&left[id]==Integer.MAX_VALUE;
    }
    Box bounds(int id,InkReliefRaster.Surface surface){
        if(id<=0||left[id]==Integer.MAX_VALUE)return new Box(0,0,surface.width(),surface.height());
        return new Box(left[id],north[id],right[id]-left[id]+1,south[id]-north[id]+1);
    }

    // Work in world columns, not screen pixels. Smaller polygons overwrite their parents.
    static final class Grid {
        private final int stride,step,rows;
        private final byte[] ids;
        private final int[] pixelX;
        Grid(InkReliefRaster.Surface s,List<AtlasRegion> regions){
            step=Math.max(1,s.step()/4);
            stride=s.columns()*s.step()/step;
            rows=s.rows()*s.step()/step;
            ids=regions.isEmpty()?null:new byte[Math.multiplyExact(stride,rows)];
            pixelX=new int[s.width()];
            for(int x=0;x<s.width();x++)
                pixelX[x]=(int)Math.floor((s.imageWest()-s.originX()+(x+.5-InkReliefRaster.PAD)/s.density())/step);
            for(int i=0;i<regions.size();i++){
                var r=regions.get(i);
                var bounds=r.bounds();
                double[] hits=new double[r.outline().size()];
                int first=Math.max(0,(int)Math.floor((bounds[1]-s.originZ())/step));
                int end=Math.min(rows,(int)Math.ceil((bounds[3]-s.originZ())/step));
                for(int z=first;z<end;z++){
                    int n=intersections(r,s.originZ()+(z+.5)*step,hits);
                    for(int k=1;k<n;k+=2){
                        int l=Math.max(0,(int)Math.ceil((hits[k-1]-s.originX())/step-.5));
                        int h=Math.min(stride,(int)Math.ceil((hits[k]-s.originX())/step-.5));
                        if(h>l)Arrays.fill(ids,z*stride+l,z*stride+h,(byte)(i+1));
                    }
                }
            }
        }
        int at(InkReliefRaster.Surface s,int x,int owner){
            if(ids==null||owner==0)return LAND;
            int col=pixelX[x];
            int row=owner<0?(-owner-2)/(2*step):((owner-1)/s.columns()*s.step()+s.step()/2)/step;
            if(col<0||col>=stride||row<0||row>=rows)return LAND;
            int id=ids[row*stride+col]&255;
            return id==0?LAND:id;
        }
    }
    static int intersections(AtlasRegion r,double z,double[] hits){
        var points=r.outline();
        int n=0;
        for(int i=0,j=points.size()-1;i<points.size();j=i++){
            // Use the same endpoint order and strict boundary test as AtlasRegion.contains.
            var a=points.get(i);var b=points.get(j);
            if((a[1]>z)!=(b[1]>z))hits[n++]=a[0]+(z-a[1])*(b[0]-a[0])/(b[1]-a[1]);
        }
        Arrays.sort(hits,0,n);
        return n;
    }

    // Only expand the world chart to individual columns when it fits the preview budget.
    static int chartScale(InkReliefRaster.Surface s){
        return s.step()==4&&s.columns()<=512&&s.rows()<=512&&s.fineGround()!=null
                &&(long)s.columns()*s.rows()*16<=2_000_000?4:1;
    }
    static NativeImage chart(InkReliefRaster.Surface surface){
        int scale=chartScale(surface);
        int width=surface.columns()*scale,height=surface.rows()*scale;
        var image=new NativeImage(width,height,false);
        var cells=surface.cells();
        int[] colours={0x5e806b,0x21455a,0x315949,0xb0c2bc,0xa39570,0xb47648,0x967b56};
        int[] northRow=new int[width];
        Arrays.fill(northRow,Integer.MIN_VALUE);
        for(int z=0;z<height;z++){
            int west=Integer.MIN_VALUE;
            for(int x=0;x<width;x++){
                int i=z/scale*surface.columns()+x/scale,cell=cells[i];
                if(cell==Integer.MIN_VALUE){
                    image.setPixelRGBA(x,z,0);
                    northRow[x]=west=Integer.MIN_VALUE;
                    continue;
                }
                int kind=TerrainSurvey.kind(cell),y=TerrainSurvey.height(cell);
                int rgb=colours[Math.min(kind,colours.length-1)];
                if(scale==4){
                    var fine=surface.fineGround()[i];
                    int column=(z&3)*4+(x&3);
                    if(fine!=null&&fine[column]!=ReliefGround.NONE){
                        y=ReliefGround.height(fine[column]);
                        rgb=switch(ReliefGround.style(fine[column])){
                            case ReliefGround.SNOW,ReliefGround.ICE -> colours[TerrainSurvey.SNOW];
                            case ReliefGround.SAND,ReliefGround.PATH -> colours[TerrainSurvey.SAND];
                            case ReliefGround.WATER -> colours[TerrainSurvey.WATER];
                            case ReliefGround.ROCK,ReliefGround.GRAVEL -> 0x707976;
                            case ReliefGround.FOREST -> colours[TerrainSurvey.FOREST];
                            default -> kind==TerrainSurvey.FOREST?colours[kind]:colours[TerrainSurvey.LAND];
                        };
                    }
                    if(surface.details()[i]!=null){
                        int top=(int)surface.altitude(surface.originX()+x+.5,surface.originZ()+z+.5,y);
                        if(top>y+1){
                            y=top;
                            rgb=kind==TerrainSurvey.FOREST?colours[kind]:0x917d5e;
                        }
                    }
                }
                int north=northRow[x]==Integer.MIN_VALUE?y:northRow[x];
                int light=Math.min(32,Math.max(-36,(y-north)*6+(west==Integer.MIN_VALUE?0:(y-west)*4)));
                if(kind!=TerrainSurvey.WATER&&Math.floorDiv(y,8)!=Math.floorDiv(north,8))light-=12;
                int red=Math.max(0,(rgb>>16)+light),green=Math.max(0,(rgb>>8&255)+light),blue=Math.max(0,(rgb&255)+light);
                image.setPixelRGBA(x,z,0xff000000|red|green<<8|blue<<16);
                northRow[x]=west=y;
            }
        }
        return image;
    }

    // One batched silhouette per world-map area, including concave outlines.
    static void island(GuiGraphics g,MapViewport camera,AtlasRegion r,boolean selected){
        var points=r.outline();
        if(points.size()<3)return;
        boolean unlocked=AtlasVisibility.regionVisible(r.id());
        var bounds=r.bounds();
        int from=Math.max(0,(int)Math.floor(camera.screenY(bounds[1])));
        int to=Math.min(camera.height(),(int)Math.ceil(camera.screenY(bounds[3])));
        if(to<=from)return;
        double[] hits=new double[points.size()];
        g.flush();
        var previous=RenderSystem.getShader();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var buffer=Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        var pose=g.pose().last().pose();
        for(int y=from;y<to;y++){
            int n=intersections(r,camera.worldZ(y+.5),hits);
            for(int k=1;k<n;k+=2){
                float x0=(float)Math.max(0,camera.screenX(hits[k-1]));
                float x1=(float)Math.min(camera.width(),camera.screenX(hits[k]));
                if(x1<=x0)continue;
                int shade=(int)(36.0*(to-y)/(to-from));
                int color=!unlocked?0x5044536d:(selected?0xd4836236:0xc326554f)+shade*0x010101;
                buffer.vertex(pose,x0,y,0).color(color).endVertex();
                buffer.vertex(pose,x0,y+1,0).color(color).endVertex();
                buffer.vertex(pose,x1,y+1,0).color(color).endVertex();
                buffer.vertex(pose,x1,y,0).color(color).endVertex();
            }
        }
        BufferUploader.drawWithShader(buffer.end());
        if(previous!=null)RenderSystem.setShader(()->previous);
    }
}
