package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.MapPolygon;
import com.biyi.atlas.map.MapViewport;
import com.biyi.atlas.map.ReliefBlocks;
import com.biyi.atlas.map.ReliefGround;
import com.biyi.atlas.map.TerrainSurvey;
import com.biyi.atlas.map.ReliefScene;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Projects the published ground and the recorded block geometry into a north-up map. */
final class InkReliefRaster {
    static final double DEPTH = .5;
    static final double ELEVATION = .68;
    static final int PAD = 2;
    private static final int[] COLORS = {0x9ab26d,0x487e98,0x72915b,0xf1efdf,0xd7c7a6,0xf36a18,0xa4a49a};
    private static final int[] GROUND_COLORS = {0x9ab26d,0x72915b,0x487e98,0xf4f7f3,0xd7c7a6,0xa4a49b,0xa1927b,0xaabfc2,0xf36a18,
            0x867a87,0x938b83,0x322f44,0x29272a,0xb49b63,0x805633};
    private static final int EMPTY = Integer.MIN_VALUE;
    private InkReliefRaster() {}

    // At most one helper in addition to the existing map worker. No client or GL calls.
    private static final Executor HELPER=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"biyi-ink-slice");
        thread.setDaemon(true);
        return thread;
    });

    // This rectangle uses the same world X and projected sea-level Z as the camera.
    record ViewBox(double west,double north,double east,double south) {
        static ViewBox visible(MapViewport camera) {
            double halfDepth=camera.height()/(2*camera.pixelsPerBlock()*DEPTH);
            return new ViewBox(camera.worldX(0),camera.centerZ()-halfDepth,
                    camera.worldX(camera.width()),camera.centerZ()+halfDepth);
        }
        ViewBox buffered() {
            int grid=32;
            return new ViewBox(Math.floor(west/grid)*grid-grid,Math.floor(north/grid)*grid-grid,
                    Math.ceil(east/grid)*grid+grid,Math.ceil(south/grid)*grid+grid);
        }
        ViewBox expand(double x,double z) {
            return new ViewBox(west-x,north-z,east+x,south+z);
        }
        boolean intersects(ViewBox box) {
            return west<box.east && east>box.west && north<box.south && south>box.north;
        }
        boolean contains(ViewBox box) {
            return west<=box.west&&north<=box.north&&east>=box.east&&south>=box.south;
        }
    }

    record Window(ViewBox box,int seaLevel,int density) {
        int supportedDensity(int maxTexture){return supportedDensity(maxTexture,5_500_000);}
        int supportedDensity(int maxTexture,int pixelLimit){
            for(int d=density;d>=2;d--){
                double w=Math.ceil((box.east-box.west)*d)+2*PAD;
                double h=Math.ceil((box.south-box.north)*DEPTH*d)+2*PAD;
                if(w<=maxTexture&&h<=maxTexture&&w*h<=pixelLimit)return d;
            }
            return 0;
        }
    }
    record Bitmap(Surface surface,int[] pixels,int[] lights) {}

    /** Only the winning face writes light. Depth and light scratch buffers stay on the worker. */
    private static final class Target {
        final int[] pixels;
        final float[] depth;
        // Low byte is packed sky/block light. The next two bytes are east/west horizon slopes.
        final int[] lights;
        final int[][] scene;
        int light=ReliefScene.OPEN_SKY;

        final int firstX,endX;
        final int[] texelX;
        final InkBlockPalette.Material[] leaves;
        final InkBlockPalette.Material log;
        final InkBlockPalette.Material[] ground;

        Target(int size,int width,int[][] scene,Map<BlockState,InkBlockPalette.Material> palette){
            firstX=0;
            endX=width;
            texelX=new int[width];
            leaves=new InkBlockPalette.Material[4];
            ground=new InkBlockPalette.Material[GROUND_COLORS.length];
            if(!palette.isEmpty())for(int i=0;i<leaves.length;i++)leaves[i]=palette.get(InkBlockPalette.leaves(i));
            log=palette.isEmpty()?null:palette.get(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
            if(!palette.isEmpty())for(int i=0;i<ground.length;i++)
                ground[i]=InkBlockPalette.terrain(palette,i,GROUND_COLORS[i]);
            this.scene=scene;
            pixels=new int[size];
            depth=new float[size];
            Arrays.fill(depth,Float.NEGATIVE_INFINITY);
            lights=scene==null?null:new int[size];
        }
        // Each slice owns its current light and its pixel range. All input data is read-only.
        Target(Target root,int start,int end){
            firstX=start;
            endX=end;
            texelX=root.texelX;
            leaves=root.leaves;
            ground=root.ground;
            log=root.log;
            scene=root.scene;
            pixels=root.pixels;
            depth=root.depth;
            lights=root.lights;
        }
        int column(int cell,int column){
            return scene==null||scene[cell]==null?ReliefScene.UNKNOWN:scene[cell][column];
        }
    }

    // The light levels are measured at preparation time, independent of the time of day.
    static int nightPixel(int abgr,int light){
        if(abgr==0)return 0;
        double sky=.32+.68*((light>>4)&15)/15.0;
        double lamp=(light&15)/15.0;
        lamp*=.24+.76*lamp;
        int r=Math.min(255,(int)((abgr&255)*(.18*sky+1.18*lamp)+lamp*36));
        int g=Math.min(255,(int)((abgr>>8&255)*(.235*sky+.91*lamp)+lamp*19));
        double blue=(abgr>>16&255);
        boolean vegetation=(abgr>>8&255)>blue*1.18&&(abgr>>8&255)>(abgr&255);
        int b=Math.min(255,(int)(blue*((vegetation?.22:.39)*sky+.57*lamp)+lamp*7));
        return 0xff000000|b<<16|g<<8|r;
    }

    static int dayPixel(int abgr,int light){
        if(abgr==0)return 0;
        int level=Math.max((light>>4)&15,light&15);
        if(level==15)return abgr;
        int shade=55+3*level;
        return 0xff000000|((abgr>>16&255)*shade/100)<<16|((abgr>>8&255)*shade/100)<<8|(abgr&255)*shade/100;
    }
    record Surface(int originX,int originZ,int step,int cellWidth,int columns,int rows,int width,int height,
                   double imageWest,double imageNorth,int referenceY,
                   int[] cells,ReliefBlocks.Cell[] details,int[][] fineGround,float[] vertices,int[] owners) {
        private int vertexIndex(int col,int row){return row*(columns+1)+col;}
        double density(){return cellWidth/(double)step;}
        double textureX(double x){return PAD+(x-imageWest)*density();}
        double textureY(double z,double altitude){
            return PAD+((z-imageNorth)*DEPTH+(referenceY-altitude)*ELEVATION)*density();
        }
        double projectedAltitude(double z,double textureY){
            return referenceY+((z-imageNorth)*DEPTH-(textureY-PAD)/density())/ELEVATION;
        }
        double altitude(double x,double z,double fallback){
            double gx=(x-originX)/step,gz=(z-originZ)/step;
            int col=(int)Math.floor(gx),row=(int)Math.floor(gz);
            if(col<0||col>=columns||row<0||row>=rows||cells[row*columns+col]==EMPTY)return fallback;
            int index=row*columns+col;
            int column=Math.floorMod((int)Math.floor(z),4)*4+Math.floorMod((int)Math.floor(x),4);
            var detail=details[index];
            int[] runs=detail==null?null:detail.runs();
            if(runs!=null){
                int next=firstRun(runs,column+1);
                if(next>0&&ReliefBlocks.column(runs[next-1])==column)return ReliefBlocks.top(runs[next-1]);
            }
            if(fineGround!=null&&fineGround[index]!=null){
                int fine=fineGround[index][column];
                if(fine!=ReliefGround.NONE)return ReliefGround.height(fine)+1;
                return fallback;
            }
            if(!isGround(cells[index],detail))return TerrainSurvey.height(cells[index]);
            int j=vertexIndex(col,row);
            double u=gx-col,v=gz-row;
            return lerp(lerp(vertices[j],vertices[j+1],u),lerp(vertices[j+columns+1],vertices[j+columns+2],u),v);
        }
        double[] worldAt(double px,double py){
            int sx=(int)Math.floor(px),sy=(int)Math.floor(py);
            if(sx<0||sx>=width||sy<0||sy>=height)return null;
            int owner=owners[sy*width+sx];
            if(owner==0)return null;
            if(owner<0)return new double[]{imageWest+(px-PAD)/density(),originZ-(owner+1)*.5};
            int i=owner-1;
            int col=i%columns,row=i/columns,j=vertexIndex(col,row);
            double u=clamp((px-textureX(originX))/cellWidth-col,0,.999999);
            double north=textureY(originZ+(double)row*step,lerp(vertices[j],vertices[j+1],u));
            double south=textureY(originZ+(row+1.0)*step,lerp(vertices[j+columns+1],vertices[j+columns+2],u));
            double v=Math.abs(south-north)<.001?.5:clamp((py-north)/(south-north),0,.999999);
            return new double[]{originX+(col+u)*step,originZ+(row+v)*step};
        }
    }

    static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,BooleanSupplier cancelled){
        return bake(area,terrain,locked,minY,maxY,maxTexture,null,cancelled);
    }

    static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,Window window,BooleanSupplier cancelled){
        return bake(area,terrain,locked,minY,maxY,maxTexture,window,Map.of(),cancelled);
    }

    static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,Window window,Map<BlockState,InkBlockPalette.Material> palette,
                       BooleanSupplier cancelled){
        return bake(area,terrain,locked,minY,maxY,maxTexture,window,palette,cancelled,null);
    }

    static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,Window window,Map<BlockState,InkBlockPalette.Material> palette,
                       BooleanSupplier cancelled,BiConsumer<Surface,Preview> preview){
        return bake(area,terrain,locked,minY,maxY,maxTexture,window,palette,cancelled,
                Runtime.getRuntime().availableProcessors()>=4?750_000:Integer.MAX_VALUE,preview);
    }

    static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,Window window,Map<BlockState,InkBlockPalette.Material> palette,
                       BooleanSupplier cancelled,int splitThreshold){
        return bake(area,terrain,locked,minY,maxY,maxTexture,window,palette,cancelled,splitThreshold,null);
    }

    private static Bitmap bake(AtlasRegion area,TerrainSurvey terrain,List<AtlasRegion> locked,int minY,int maxY,
                       int maxTexture,Window window,Map<BlockState,InkBlockPalette.Material> palette,
                       BooleanSupplier cancelled,int splitThreshold,BiConsumer<Surface,Preview> preview){
        var bounds=area.bounds();
        int step=TerrainSurvey.SPACING;
        int originX,originZ,cols,rows,width,cellWidth=8;
        int windowHeight=0;
        if(window!=null){
            var box=window.box;
            // Include all world columns that can project into the viewport, even on tall buildings.
            // The extra cells supply neighboring terrain heights at the sampling boundary.
            int halo=terrain.hasScene()?32:2*step;
            bounds[0]=Math.max(bounds[0],box.west-halo);
            bounds[1]=Math.max(bounds[1],box.north+(minY-window.seaLevel)*ELEVATION/DEPTH-halo);
            bounds[2]=Math.min(bounds[2],box.east+halo);
            bounds[3]=Math.min(bounds[3],box.south+(maxY-window.seaLevel)*ELEVATION/DEPTH+halo);
            if(bounds[0]>=bounds[2]||bounds[1]>=bounds[3])return null;
            int density=window.supportedDensity(maxTexture);
            if(density==0)return null;
            cellWidth=step*density;
            windowHeight=(int)Math.ceil((box.south-box.north)*DEPTH*density)+2*PAD;
        }
        while(true){
            originX=Math.floorDiv((int)Math.floor(bounds[0]),step)*step;
            originZ=Math.floorDiv((int)Math.floor(bounds[1]),step)*step;
            double cx=Math.max(1,Math.ceil((bounds[2]-originX)/step)),cz=Math.max(1,Math.ceil((bounds[3]-originZ)/step));
            if(window!=null){
                cols=(int)cx;rows=(int)cz;
                width=(int)Math.ceil((window.box.east-window.box.west)*cellWidth/step)+2*PAD;
                break;
            }
            double w=cx*cellWidth+2*PAD,h=cz*DEPTH*cellWidth+Math.ceil(((double)maxY-minY)*ELEVATION*cellWidth/step)+2*PAD+1;
            if(w<=maxTexture&&h<=maxTexture&&w*h<=3_500_000){
                cols=(int)cx;rows=(int)cz;width=(int)w;break;
            }
            if(cellWidth>4)cellWidth=4;
            else step*=2;
        }
        var concealed=locked.stream().map(r->new Mask(r.outline(),r.bounds())).toList();
        var cells=new int[cols*rows];
        var details=new ReliefBlocks.Cell[cols*rows];
        var scenes=terrain.hasScene()?new int[cols*rows][]:null;
        var fineGround=window==null&&scenes==null?null:new int[cols*rows][];
        Arrays.fill(cells,EMPTY);
        double[] crossings=new double[area.outline().size()];
        int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
        for(int z=0;z<rows;z++){
            if(cancelled.getAsBoolean())return null;
            int count=InkFrontiers.intersections(area,originZ+z*step+step/2,crossings);
            int next=0;
            for(int x=0;x<cols;x++){
                int left=originX+x*step,top=originZ+z*step,wx=left+step/2,wz=top+step/2;
                while(next<count && crossings[next]<=wx)next++;
                if((next&1)==0)continue;
                int gx=Math.floorDiv(wx,TerrainSurvey.SPACING),gz=Math.floorDiv(wz,TerrainSurvey.SPACING);
                if(!terrain.has(gx,gz))continue;
                boolean hidden=false;
                for(var mask:concealed)if(mask.intersects(left,top,step)){hidden=true;break;}
                if(hidden)continue;
                int sample=terrain.get(gx,gz);
                int altitude=TerrainSurvey.height(sample);
                if(altitude<minY||altitude>=maxY)continue;
                if(terrain.buildingAt(wx,wz))
                    sample=(TerrainSurvey.BUILDING<<16)|(sample&0xff00ffff);
                int index=z*cols+x;
                cells[index]=sample;
                if(scenes!=null)scenes[index]=terrain.sceneAt(gx,gz);
                if(step==TerrainSurvey.SPACING){
                    var detail=terrain.reliefAt(gx,gz);
                    details[index]=detail;
                    if(fineGround!=null)fineGround[index]=terrain.groundAt(gx,gz);
                    if(window==null&&fineGround!=null&&fineGround[index]!=null){
                        for(int i=0;i<16;i++){
                            int fine=fineGround[index][i];
                            if(fine==ReliefGround.NONE)continue;
                            int y=ReliefGround.height(fine);
                            if(y<minY||y>=maxY)continue;
                            int rise=scenes[index]==null?0:ReliefScene.rise(scenes[index][i]);
                            min=Math.min(min,y);
                            max=Math.max(max,Math.min(maxY,y+1+rise));
                        }
                    }
                    if(window==null&&detail!=null)for(int run:detail.runs()){
                        if(ReliefBlocks.bottom(run)>=minY&&ReliefBlocks.top(run)<=maxY){
                            min=Math.min(min,ReliefBlocks.bottom(run));
                            max=Math.max(max,ReliefBlocks.top(run));
                        }
                    }
                }
                min=Math.min(min,altitude);max=Math.max(max,altitude);
            }
        }
        if(min==Integer.MAX_VALUE)return null;
        int[] ground=groundUnderLegacyRoofs(cells,details,cols,step,cancelled);
        if(ground==null)return null;
        float[] vertices=new float[(cols+1)*(rows+1)];
        for(int z=0;z<=rows;z++){
            if(cancelled.getAsBoolean())return null;
            for(int x=0;x<=cols;x++){
                int sum=0,count=0;
                for(int iz=Math.max(0,z-1);iz<=z&&iz<rows;iz++)
                    for(int ix=Math.max(0,x-1);ix<=x&&ix<cols;ix++){
                        int sample=ground[iz*cols+ix];
                        if(sample!=EMPTY){sum+=TerrainSurvey.height(sample);count++;}
                    }
                vertices[z*(cols+1)+x]=count==0?0:sum/(float)count;
            }
        }
        int height=window!=null?windowHeight:(int)Math.ceil(rows*DEPTH*cellWidth+(max-min)*ELEVATION*cellWidth/step)+2*PAD+1;
        var target=new Target(width*height,width,scenes,palette);
        var surface=new Surface(originX,originZ,step,cellWidth,cols,rows,width,height,
                window!=null?window.box.west:originX,window!=null?window.box.north:originZ,window!=null?window.seaLevel:max,
                cells,details,fineGround,vertices,new int[target.pixels.length]);
        if(preview!=null && window==null && step==4 && target.pixels.length>=500_000){
            try{
                var draft=previewPixels(surface,scenes,minY,maxY,cancelled);
                if(draft!=null)preview.accept(surface,draft);
            }catch(RuntimeException failure){
                com.mojang.logging.LogUtils.getLogger().warn("Skipping temporary ink preview",failure);
            }
            if(cancelled.getAsBoolean())return null;
        }
        double density=surface.density();
        int grid=density>=6?8:density>=3?4:2;
        for(int x=0;x<width;x++)target.texelX[x]=texel(surface.imageWest+(x+.5-PAD)/density,grid);
        // Split at a world column boundary so horizon cache entries also have a single writer.
        int split=0;
        if(target.pixels.length>=splitThreshold){
            double mid=Math.floor(surface.imageWest+(width/2.0-PAD)/density);
            split=(int)Math.ceil(surface.textureX(mid)-.5);
        }
        if(!slices(target,split,t->paintCells(surface,t,ground,minY,maxY,palette,cancelled)))return null;
        if(scenes!=null&&step==4&&!slices(target,split,t->sealGround(surface,t,minY,maxY,cancelled)))return null;
        if(scenes!=null&&step==4&&!shadeTerrain(surface,target,split,cancelled))return null;
        return new Bitmap(surface,target.pixels,target.lights);
    }

    // Use one pixel per two blocks, back to front, without touching picking data.
    record Preview(int width,int height,int[] pixels){
        void span(int x,int top,int bottom,int rgb){
            if(top>=height||bottom<0)return;
            if(top>=0)pixels[top*width+x]=color(rgb,1);
            if(bottom<=top)return;
            int shade=color(rgb,.74);
            for(int p=Math.max(0,top+1);p<=Math.min(height-1,bottom);p++)pixels[p*width+x]=shade;
        }
    }
    static Preview previewPixels(Surface s,int[][] scenes,int minY,int maxY,BooleanSupplier cancelled){
        int stride=s.cellWidth/2;
        int width=(s.width+stride-1)/stride,height=(s.height+stride-1)/stride;
        var draft=new Preview(width,height,new int[width*height]);
        int[] previous=new int[width],colors=new int[width];
        for(int row=0;row<s.rows*2;row++){
            if(cancelled.getAsBoolean())return null;
            int z=s.originZ+row*2+1;
            for(int col=0;col<s.columns*2;col++){
                int i=(row>>1)*s.columns+(col>>1);
                int x=PAD/stride+col,sample=s.cells[i];
                if(sample==EMPTY){colors[x]=0;continue;}
                int kind=TerrainSurvey.kind(sample);
                int column=(row&1)*8+(col&1)*2+5;
                int[] runs=s.details[i]==null?null:s.details[i].runs();
                int first=runs==null?0:firstRun(runs,column);
                boolean blocks=runs!=null&&first<runs.length&&ReliefBlocks.column(runs[first])==column;
                int[] ground=s.fineGround==null?null:s.fineGround[i];
                boolean fine=ground!=null&&ground[column]!=ReliefGround.NONE;
                int y=fine?ReliefGround.height(ground[column])+1:TerrainSurvey.height(sample);
                int scene=scenes==null||scenes[i]==null?ReliefScene.UNKNOWN:scenes[i][column];
                // Bridge only consecutive terrain samples, never roofs, tree crowns or masked cells.
                if((fine||!blocks&&kind!=TerrainSurvey.BUILDING)&&y>=minY&&y<=maxY){
                    int rgb=COLORS[Math.min(kind,COLORS.length-1)];
                    if(fine){
                        int style=ReliefGround.style(ground[column]);
                        if(style<GROUND_COLORS.length)rgb=GROUND_COLORS[style];
                        if(style==ReliefGround.WATER)rgb=waterColor(ReliefScene.depth(scene));
                    }
                    int py=(int)Math.floor(s.textureY(z,y)/stride);
                    if(colors[x]!=0&&py>previous[x]+1)draft.span(x,previous[x],py-1,colors[x]);
                    draft.span(x,py,py,rgb);
                    previous[x]=py;
                    colors[x]=rgb;
                }else{
                    colors[x]=0;
                    if(!blocks&&!fine){
                        int py=(int)Math.floor(s.textureY(z,y)/stride);
                        draft.span(x,py,py,COLORS[TerrainSurvey.BUILDING]);
                    }
                }
                if(blocks){
                    for(int j=first;j<runs.length&&ReliefBlocks.column(runs[j])==column;j++){
                        int top=Math.min(maxY,ReliefBlocks.top(runs[j])),low=Math.max(minY,ReliefBlocks.bottom(runs[j]));
                        if(top>low)draft.span(x,(int)Math.floor(s.textureY(z,top)/stride),
                                (int)Math.floor(s.textureY(z,low)/stride),inkMaterial(ReliefBlocks.rgb(runs[j]),kind));
                    }
                }else if(fine&&ReliefScene.rise(scene)>0){
                    int cap=y+ReliefScene.rise(scene);
                    if(cap>maxY||y<minY)continue;
                    int base=Math.max(y,cap-ReliefScene.depth(scene));
                    int underside=(int)Math.floor(s.textureY(z,base)/stride);
                    if(ReliefScene.trunk(scene))draft.span(x,underside,(int)Math.floor(s.textureY(z,y)/stride),0x674a30);
                    if(base<cap)draft.span(x,(int)Math.floor(s.textureY(z,cap)/stride),underside,leafColor(scene));
                }
            }
        }
        return draft;
    }

    private static boolean slices(Target target,int split,Predicate<Target> draw){
        if(split<=0||split>=target.endX)return draw.test(target);
        var right=CompletableFuture.supplyAsync(()->draw.test(new Target(target,split,target.endX)),HELPER);
        boolean left,completed;
        try{
            left=draw.test(new Target(target,0,split));
        }finally{
            completed=right.join();
        }
        return left&&completed;
    }

    private static boolean paintCells(Surface surface,Target target,int[] ground,int minY,int maxY,
                                      Map<BlockState,InkBlockPalette.Material> palette,BooleanSupplier cancelled){
        int originX=surface.originX,originZ=surface.originZ,step=surface.step,cols=surface.columns;
        var details=surface.details;
        var fineGround=surface.fineGround;
        for(int z=0;z<surface.rows;z++){
            if(cancelled.getAsBoolean())return false;
            for(int x=0;x<cols;x++){
                int index=z*cols+x,sample=surface.cells[index];
                // The halo supplies terrain and light, but cannot contribute visible faces.
                if(sample==EMPTY||surface.textureX(originX+x*step)>=target.endX+.5
                        ||surface.textureX(originX+(x+1)*step)<target.firstX-.5)continue;
                if(fineGround!=null&&fineGround[index]!=null){
                    paintFineGround(surface,target,index,x,z,minY,maxY);
                    if(details[index]==null)continue;
                }
                if(ground[index]!=EMPTY)paint(surface,target,index,x,z,TerrainSurvey.kind(ground[index]));
                if(details[index]!=null)paintBlocks(surface,target,x,z,minY,maxY,palette);
                else if(sample!=EMPTY&&TerrainSurvey.kind(sample)==TerrainSurvey.BUILDING){
                    // Old snapshots only know the roof altitude. Paint a roof without inventing a supporting slope.
                    int wx=originX+x*step,wz=originZ+z*step;
                    target.light=faceLight(ReliefScene.groundLight(target.column(index,0)),sample,SOLID);
                    face(surface,target,wx,wx+step,wz,wz+step,TerrainSurvey.height(sample),
                            TerrainSurvey.height(sample),color(COLORS[TerrainSurvey.BUILDING],1),null,false);
                }
            }
        }
        return true;
    }

    /** Maximum rise/run in each direction, mapped to 0..254 by slope/(1+slope).
     * Stop at the first missing column so hidden regions cannot cast shadows. */
    static int horizon(short[] heights,int index,int step,int limit,int y){
        int rise=0,run=1;
        for(int n=1;n<=limit;n++){
            int h=heights[index+n*step];
            if(h==Short.MIN_VALUE)break;
            if((h-y)*run>rise*n){rise=h-y;run=n;}
        }
        return 254*rise/(rise+run);
    }

    /**
     * Chunk-local run lists may stop at different depths. Trace only the continuous
     * floor of each north/south strip after all real faces have won the depth test.
     * A floating canopy, a missing column or a clipped cell is not a floor.
     */
    private static boolean sealGround(Surface s,Target t,int minY,int maxY,BooleanSupplier cancelled){
        double density=s.density();
        int start=Math.max(0,(int)Math.floor(s.imageWest-s.originX+(t.firstX-PAD)/density));
        int limit=Math.min(s.columns*4,(int)Math.ceil(s.imageWest-s.originX+(t.endX-PAD)/density));
        for(int x=start;x<limit;x++){
            if(cancelled.getAsBoolean())return false;
            int px=Math.max(t.firstX,(int)Math.ceil(s.textureX(s.originX+x)-.5));
            int end=Math.min(t.endX,(int)Math.ceil(s.textureX(s.originX+x+1)-.5));
            int last=-1,from=0,support=minY,lastTop=minY;
            for(int z=0;z<s.rows*4;z++){
                int i=(z>>2)*s.columns+(x>>2),col=(z&3)*4+(x&3);
                if(s.cells[i]==EMPTY){last=-1;continue;}
                int[] ground=s.fineGround[i];
                int top,bottom=minY;
                if(ground!=null&&ground[col]!=ReliefGround.NONE){
                    top=ReliefGround.height(ground[col])+1;
                }else{
                    var detail=s.details[i];
                    if(detail==null){last=-1;continue;}
                    int[] runs=detail.runs();
                    int first=firstRun(runs,col);
                    if(first==runs.length||ReliefBlocks.column(runs[first])!=col){last=-1;continue;}
                    // Ignore detached foliage. Keep the floor separate from the next
                    // run above an air gap, even when the roof is made of stone.
                    if((runs[first]>>>26)==MapColor.PLANT.id)continue;
                    bottom=ReliefBlocks.bottom(runs[first]);
                    top=ReliefBlocks.top(runs[first]);
                    for(int j=first+1;j<runs.length&&ReliefBlocks.column(runs[j])==col&&ReliefBlocks.bottom(runs[j])==top;j++)
                        top=ReliefBlocks.top(runs[j]);
                }
                if(top<=minY||top>maxY){last=-1;continue;}
                int to=(int)Math.ceil(s.textureY(s.originZ+z,top)-.5);
                // A bridge can hide the floor from the sampler. Keep the near bank
                // until the far bank is measured, without treating the span as ground.
                int span=z-last;
                if(last>=0&&span<=32&&bottom>lastTop+1)continue;
                // Beyond adjacent samples allow one block of descent per skipped
                // column, but never extend a high bridge down to the valley floor.
                if(last>=0&&span<=32&&support<=top+Math.min(12,Math.max(4,span))&&to>from&&from>0&&to<s.height){
                    for(int xx=px;xx<end;xx++){
                        int a=(from-1)*s.width+xx,b=to*s.width+xx;
                        if(s.owners[a]==0||s.owners[b]==0)continue;
                        for(int y=from;y<to;y++){
                            int k=y*s.width+xx;
                            if(s.owners[k]!=0)continue;
                            int source=y-from<to-y?a:b;
                            t.pixels[k]=t.pixels[source];
                            t.lights[k]=t.lights[source];
                            // Pick the ground strip itself, not a canopy occluding either endpoint.
                            double dz=last+1+(z-last-1)*(y+.5-from)/(to-from);
                            t.depth[k]=(float)dz;
                            s.owners[k]=-2-2*Math.min(z-1,(int)dz);
                        }
                    }
                }
                from=(int)Math.ceil(s.textureY(s.originZ+z+1,top)-.5);
                last=z;
                support=bottom;
                lastTop=top;
            }
        }
        return true;
    }

    /** Scan the 32-block crop halo once per visible column. No sun angle is baked into the image. */
    private static boolean shadeTerrain(Surface s,Target target,int split,BooleanSupplier cancelled){
        int stride=s.columns*4;
        int count=s.cells.length*16;
        if(count>8_000_000)return true;
        short[] heights=new short[count];
        Arrays.fill(heights,Short.MIN_VALUE);
        for(int i=0;i<s.cells.length;i++){
            if(i%s.columns==0&&cancelled.getAsBoolean())return false;
            if(s.cells[i]==EMPTY)continue;
            int base=(i/s.columns)*4*stride+(i%s.columns)*4;
            int[] ground=s.fineGround[i];
            if(ground!=null){
                for(int c=0;c<16;c++)if(ground[c]!=ReliefGround.NONE)
                    heights[base+(c>>2)*stride+(c&3)]=(short)(ReliefGround.height(ground[c])+1+ReliefScene.rise(target.column(i,c)));
            }
            if(s.details[i]!=null){
                for(int run:s.details[i].runs()){
                    int c=ReliefBlocks.column(run);
                    heights[base+(c>>2)*stride+(c&3)]=(short)ReliefBlocks.top(run);
                }
            }
        }
        short[] horizons=new short[count];
        Arrays.fill(horizons,(short)-1);
        double density=s.density();
        int[] worldX=new int[s.width];
        for(int x=0;x<s.width;x++)worldX[x]=(int)Math.floor(s.imageWest-s.originX+(x+.5-PAD)/density);
        // Resolve any rounding ambiguity at fractional projection origins.
        while(split>0&&split<s.width&&worldX[split-1]==worldX[split])split++;
        return slices(target,split,t->shadeColumns(s,t,heights,horizons,worldX,cancelled));
    }

    private static boolean shadeColumns(Surface s,Target target,short[] heights,short[] horizons,int[] worldX,
                                        BooleanSupplier cancelled){
        int stride=s.columns*4;
        double density=s.density();
        int offset=Math.max(1,(int)Math.round(density));
        int lastIndex=-1,lastWallY=0,lastWall=0;
        for(int y=0;y<s.height;y++){
            if(cancelled.getAsBoolean())return false;
            double projected=(y+.5-PAD)/density+(s.imageNorth-s.originZ)*DEPTH;
            for(int x=target.firstX;x<target.endX;x++){
                int i=y*s.width+x;
                if(s.owners[i]>=0)continue;
                int wx=worldX[x];
                int wz=(-s.owners[i]-2)/2;
                if(wx<0||wx>=stride||wz<0||wz>=s.rows*4)continue;
                double altitude=s.referenceY+(target.depth[i]*DEPTH-projected)/ELEVATION;
                int index=wz*stride+wx;
                int h=heights[index];
                if(h==Short.MIN_VALUE)continue;
                if(horizons[index]==-1){
                    int east=horizon(heights,index,1,Math.min(32,stride-1-wx),h);
                    int west=horizon(heights,index,-1,Math.min(32,wx),h);
                    horizons[index]=(short)(east|(west<<8));
                }
                int horizon=horizons[index]&65535;
                // Vertically exposed walls and ground below overhangs see a lower sky.
                if(altitude<h-1.0){
                    int wallY=(int)Math.ceil(altitude);
                    // Consecutive texels on one wall share the same horizon, even at 8x.
                    if(index!=lastIndex||wallY!=lastWallY){
                        int east=horizon(heights,index,1,Math.min(8,stride-1-wx),wallY);
                        int west=horizon(heights,index,-1,Math.min(8,wx),wallY);
                        lastWall=Math.max(east,horizon&255)|(Math.max(west,horizon>>>8)<<8);
                        lastIndex=index;
                        lastWallY=wallY;
                    }
                    horizon=lastWall;
                }
                target.lights[i]|=horizon<<8;
                // The depth gradient gives curved walls and leaf clusters a lit and a shaded side.
                double slope=0;
                if(x>=offset&&x+offset<s.width&&s.owners[i-offset]!=0&&s.owners[i+offset]!=0)
                    slope=clamp((target.depth[i+offset]-target.depth[i-offset])*.32,-1,1);
                int abgr=target.pixels[i];
                // Local occlusion keeps recesses legible even at noon.
                // Suppress the bright fringe where a nearby treetop occludes a lower surface.
                double occlusion=.00058*((horizon&255)+(horizon>>>8));
                double scale=1+.135*slope*(1-occlusion*3)-occlusion;
                if(altitude<h-1.0)scale-=.075*Math.min(1,(h-altitude-1)*.25);
                int red=Math.min(255,(int)((abgr&255)*scale));
                int green=Math.min(255,(int)((abgr>>8&255)*scale));
                int blue=Math.min(255,(int)((abgr>>16&255)*scale));
                target.pixels[i]=0xff000000|blue<<16|green<<8|red;
            }
        }
        return true;
    }

    private record Mask(List<double[]> outline,double[] bounds){
        boolean intersects(int x,int z,int step){
            return x<=bounds[2]&&x+step>=bounds[0]&&z<=bounds[3]&&z+step>=bounds[1]
                    &&MapPolygon.intersectsRect(outline,x,z,x+step,z+step);
        }
    }

    private static boolean isGround(int sample,ReliefBlocks.Cell detail){
        return sample!=EMPTY&&detail==null&&TerrainSurvey.kind(sample)!=TerrainSurvey.BUILDING;
    }

    // Winning faces carry the material and local climate through the same depth test as their ink.
    static final int SOLID=0, WATER=1, LAVA=2, LEAVES=3;
    static int faceLight(int light,int sample,int material){
        int climate=TerrainSurvey.precipitation(sample);
        if(climate==TerrainSurvey.UNSURVEYED&&TerrainSurvey.kind(sample)==TerrainSurvey.SNOW)climate=TerrainSurvey.SNOWFALL;
        return (material==LAVA?light|15:light)|((material|(climate<<2))<<24);
    }
    static int lightChannels(int light){
        // Red stores four bits of sky and four bits of surface data. G/B/A are lamp and horizons.
        return (light&0xf0)|((light>>>24)&15)|((light&15)*17<<8)|((light&0xffff00)<<8);
    }
    private static boolean bank(Surface s,int x,int z,int style,int height){
        int dx=x-s.originX,dz=z-s.originZ;
        if(dx<0||dz<0||dx>=s.columns*4||dz>=s.rows*4)return false;
        int[] fine=s.fineGround[(dz>>2)*s.columns+(dx>>2)];
        if(fine==null)return false;
        int v=fine[(dz&3)*4+(dx&3)];
        return v!=ReliefGround.NONE&&ReliefGround.style(v)!=style&&ReliefGround.height(v)>=height-1;
    }
    private static void paintFineGround(Surface surface,Target target,int index,int col,int row,int minY,int maxY){
        int[] samples=surface.fineGround[index];
        var detail=surface.details[index];
        int x0=surface.originX+col*surface.step,z0=surface.originZ+row*surface.step;
        for(int i=0;i<samples.length;i++){
            int sample=samples[i];
            if(sample==ReliefGround.NONE)continue;
            int altitude=ReliefGround.height(sample);
            boolean hasRuns=false;
            if(detail!=null){
                int[] runs=detail.runs();
                int first=firstRun(runs,i);
                hasRuns=first<runs.length&&ReliefBlocks.column(runs[first])==i;
                if(hasRuns&&ReliefBlocks.bottom(runs[first])<=altitude)continue;
            }
            int style=ReliefGround.style(sample);
            if(altitude<minY||altitude>=maxY||style>=GROUND_COLORS.length)continue;
            int x=x0+(i&3),z=z0+(i>>2),top=altitude+1;
            boolean fluid=style==ReliefGround.WATER||style==ReliefGround.LAVA;
            int scene=target.column(index,i);
            double bottom=groundSouth(surface,index,i,x,z,top);
            if(fluid)bottom=Math.max(bottom,top-ReliefScene.depth(scene));
            double drop=Double.isFinite(bottom)?Math.max(0,top-bottom):0;
            double grain=(Math.floorMod(x*73856093^z*19349663,37)-18)*.001;
            int rgb=GROUND_COLORS[style];
            boolean snow=style==ReliefGround.SNOW;
            int terrain=surface.cells[index];
            int type=style==ReliefGround.WATER?WATER:style==ReliefGround.LAVA?LAVA:SOLID;
            target.light=faceLight(ReliefScene.groundLight(scene),terrain,type);
            double light=1+grain+Math.min(snow?.028:.11,drop*.024);
            var material=target.ground[style];
            if(fluid){
                boolean shore=bank(surface,x-1,z,style,altitude)||bank(surface,x+1,z,style,altitude)
                        ||bank(surface,x,z-1,style,altitude)||bank(surface,x,z+1,style,altitude);
                if(type==WATER){
                    rgb=waterColor(ReliefScene.depth(scene));
                    if(shore)light+=.07;
                }else{
                    rgb=shore?0xb64113:ReliefScene.depth(scene)>2?0xff891c:0xf36a18;
                    light+=grain*3;
                }
            }
            blockTop(surface,target,x,z,top,color(rgb,light),material==null?null:material.top());
            if(drop>0){
                int substrate=ReliefScene.depth(scene);
                if(snow&&drop>1&&ReliefScene.rise(scene)==0&&(substrate==ReliefGround.ROCK||substrate==ReliefGround.SOIL)){
                    paintSide(surface,target,x,z,Math.max(minY,bottom),top-1,color(GROUND_COLORS[substrate],.73+grain),null);
                    bottom=top-1;
                }
                paintSide(surface,target,x,z,Math.max(minY,bottom),top,color(rgb,(snow?.68:fluid?.91:.72)+grain),
                        material==null?null:material.south());
            }
            int cap=top+ReliefScene.rise(scene);
            if(hasRuns||cap<=top||cap>maxY)continue;
            int base=Math.max(top,cap-ReliefScene.depth(scene));
            if(ReliefScene.trunk(scene)){
                target.light=faceLight(ReliefScene.groundLight(scene),terrain,SOLID);
                var log=target.log;
                paintSide(surface,target,x,z,top,base,color(0x5b4631,.81),log==null?null:log.south());
                if(base==cap){
                    target.light=faceLight(ReliefScene.topLight(scene),terrain,SOLID);
                    blockTop(surface,target,x,z,cap,color(0x987045,1),log==null?null:log.top());
                }
            }
            if(base==cap)continue;
            // No support is invented below the measured leaf cap.
            int leaves=leafColor(scene);
            var leaf=target.leaves[ReliefScene.foliage(scene)];
            target.light=faceLight(ReliefScene.topLight(scene),terrain,LEAVES);
            blockTop(surface,target,x,z,cap,color(leaves,1+grain*5),leaf==null?null:leaf.top());
            paintSide(surface,target,x,z,base,cap,color(leaves,.68+grain*3),leaf==null?null:leaf.south());
        }
    }

    private static int leafColor(int scene){
        return switch(ReliefScene.foliage(scene)){
            case 1 -> 0x406650;
            case 2 -> 0x8da255;
            case 3 -> 0xe9aebd;
            default -> 0x648340;
        };
    }

    // The bed shows through shallow water. Below six blocks the tint changes more slowly.
    private static final int[] WATER_COLORS={
            0x90c2af,0x73b6ad,0x5ea9ab,0x509da7,0x4593a3,
            0x3e89a0,0x397f9b,0x357696,0x326e91,0x2e688c,
            0x2b6287,0x285c82,0x25577d,0x225278,0x204e73
    };
    // Zero denotes an old snapshot or an unmeasured bed, not a shallow pool.
    static int waterColor(int depth){
        if(depth==0)return GROUND_COLORS[ReliefGround.WATER];
        return WATER_COLORS[Math.min(15,depth)-1];
    }

    private static double groundSouth(Surface surface,int index,int column,int x,int z,int top){
        int next=(column>>2)==3?index+surface.columns:index;
        if(next>=surface.cells.length||surface.cells[next]==EMPTY)return Double.NaN;
        int neighborColumn=(column+4)&15;
        var fine=surface.fineGround[next];
        if(fine!=null&&fine[neighborColumn]!=ReliefGround.NONE&&ReliefGround.height(fine[neighborColumn])<top)
            return ReliefGround.height(fine[neighborColumn])+1;
        if(fine!=null&&surface.details[next]==null)return Double.NaN;
        var detail=surface.details[next];
        if(detail==null)return isGround(surface.cells[next],null)?surface.altitude(x+.5,z+1,top):Double.NaN;
        double bottom=Double.NaN;
        int[] runs=detail.runs();
        for(int i=firstRun(runs,neighborColumn);i<runs.length&&ReliefBlocks.column(runs[i])==neighborColumn;i++){
            int run=runs[i];
            if(ReliefBlocks.bottom(run)>top)break;
            bottom=Math.min(top,ReliefBlocks.top(run));
        }
        return bottom;
    }

    /** Extend nearby ground under old roof samples, without using the roof as a ground-height measurement. */
    private static int[] groundUnderLegacyRoofs(int[] cells,ReliefBlocks.Cell[] details,int columns,int step,BooleanSupplier cancelled){
        int[] ground=new int[cells.length];
        Arrays.fill(ground,EMPTY);
        var frontier=new IntArrayFIFOQueue();
        for(int i=0;i<cells.length;i++){
            if(i%columns==0&&cancelled.getAsBoolean())return null;
            if(isGround(cells[i],details[i])){
                ground[i]=cells[i];
                frontier.enqueue(i);
            }
        }
        for(int distance=0;distance<Math.max(1,16/step)&&!frontier.isEmpty();distance++){
            if(cancelled.getAsBoolean())return null;
            int count=frontier.size();
            for(int n=0;n<count;n++){
                int index=frontier.dequeueInt();
                if(index%columns>0)extendGround(cells,details,ground,index,index-1,frontier);
                if(index%columns<columns-1)extendGround(cells,details,ground,index,index+1,frontier);
                if(index>=columns)extendGround(cells,details,ground,index,index-columns,frontier);
                if(index+columns<cells.length)extendGround(cells,details,ground,index,index+columns,frontier);
            }
        }
        return ground;
    }

    private static void extendGround(int[] cells,ReliefBlocks.Cell[] details,int[] ground,int from,int to,IntArrayFIFOQueue frontier){
        int sample=cells[to];
        if(ground[to]!=EMPTY||sample==EMPTY||details[to]!=null||TerrainSurvey.kind(sample)!=TerrainSurvey.BUILDING)return;
        int y=Math.min(TerrainSurvey.height(ground[from]),TerrainSurvey.height(sample));
        ground[to]=(ground[from]&0xffff0000)|(y&0xffff);
        frontier.enqueue(to);
    }

    private static void paint(Surface surface,Target target,int index,int col,int row,int kind){
        int j=surface.vertexIndex(col,row),s=surface.step;
        double a=surface.vertices[j],b=surface.vertices[j+1];
        double c=surface.vertices[j+surface.columns+1],d=surface.vertices[j+surface.columns+2];
        double du=(b+d-a-c)/(2*s),dv=(c+d-a-b)/(2*s);
        double slope=Math.hypot(du,dv);
        double light=clamp(1+(.15*du+.30*dv)/Math.sqrt(1+slope*slope),.72,1.15);
        boolean water=kind==TerrainSurvey.WATER;
        int rgb=COLORS[Math.min(kind,COLORS.length-1)];
        if(water){
            boolean shore=(col>0&&land(surface.cells[index-1]))||(col+1<surface.columns&&land(surface.cells[index+1]))
                    ||(row>0&&land(surface.cells[index-surface.columns]))
                    ||(row+1<surface.rows&&land(surface.cells[index+surface.columns]));
            light=shore?1.12:.95;
        }
        double left=surface.textureX(surface.originX+(double)col*s);
        int first=Math.max(target.firstX,(int)Math.ceil(left-.5)),end=Math.min(target.endX,(int)Math.ceil(left+surface.cellWidth-.5));
        for(int x=first;x<end;x++){
            double u=(x+.5-left)/surface.cellWidth,n=lerp(a,b,u),f=lerp(c,d,u);
            double north=surface.textureY(surface.originZ+(double)row*s,n);
            double south=surface.textureY(surface.originZ+(row+1.0)*s,f);
            int from=(int)Math.ceil(Math.min(north,south)-.5);
            int endY=Math.max(from+1,(int)Math.ceil(Math.max(north,south)-.5));
            for(int y=Math.max(0,from);y<Math.min(surface.height,endY);y++){
                double v=Math.abs(south-north)<.001?.5:clamp((y+.5-north)/(south-north),0,1);
                double altitude=lerp(n,f,v);
                double distance=Math.abs(altitude-16*Math.rint(altitude/16));
                double ink=water?0:.16*Math.min(1,slope*2)
                        *Math.max(0,1-distance/Math.max(.68,slope));
                int worldX=surface.originX+col*s+(int)(u*s),worldZ=surface.originZ+row*s+(int)(v*s);
                double grain=(Math.floorMod(worldX*73856093^worldZ*19349663,41)-20)*.0012;
                target.light=faceLight(ReliefScene.groundLight(target.column(index,(worldZ&3)*4+(worldX&3))),
                        surface.cells[index],water?WATER:kind==TerrainSurvey.LAVA?LAVA:SOLID);
                plot(surface,target,x,y,row*s+v*s,color(rgb,light*(1-ink)+grain),index+1);
            }
        }
    }
    private static void paintBlocks(Surface surface,Target target,int col,int row,int minY,int maxY,
                                    Map<BlockState,InkBlockPalette.Material> palette){
        int index=row*surface.columns+col;
        var detail=surface.details[index];
        int[] runs=detail.runs();
        int x0=surface.originX+col*surface.step,z0=surface.originZ+row*surface.step;
        int kind=TerrainSurvey.kind(surface.cells[index]);
        int visitedColumn=-1,cursor=0;
        for(int i=0;i<runs.length;i++){
            int run=runs[i],column=ReliefBlocks.column(run);
            int blockX=x0+(column&3),blockZ=z0+(column>>2);
            int bottom=Math.max(minY,ReliefBlocks.bottom(run)),top=Math.min(maxY,ReliefBlocks.top(run));
            if(bottom>=top||surface.textureY(blockZ,top)>surface.height+.5
                    ||surface.textureY(blockZ+1,bottom)<-.5)continue;
            var state=detail.material(i);
            var material=state==null?null:palette.get(state);
            boolean shaped=material!=null&&!material.outline().isEmpty();
            boolean covered=!shaped&&i+1<runs.length&&ReliefBlocks.column(runs[i+1])==column
                    &&ReliefBlocks.bottom(runs[i+1])==top&&top<maxY&&!inset(detail.material(i+1),palette);
            int neighborIndex=(column>>2)==3?index+surface.columns:index;
            boolean edge=neighborIndex>=surface.cells.length||surface.cells[neighborIndex]==EMPTY;
            var neighbor=edge?null:surface.details[neighborIndex];
            int neighborColumn=(column+4)&15;
            int[] neighborRuns=neighbor==null?null:neighbor.runs();
            if(!shaped&&neighborRuns!=null){
                // Both lists are ordered by increasing Y. Discard buried faces before shading.
                if(visitedColumn!=column){
                    visitedColumn=column;
                    cursor=firstRun(neighborRuns,neighborColumn);
                }
                while(cursor<neighborRuns.length&&ReliefBlocks.column(neighborRuns[cursor])==neighborColumn
                        &&ReliefBlocks.top(neighborRuns[cursor])<=bottom)cursor++;
                if(covered&&cursor<neighborRuns.length&&ReliefBlocks.column(neighborRuns[cursor])==neighborColumn
                        &&ReliefBlocks.bottom(neighborRuns[cursor])<=bottom&&ReliefBlocks.top(neighborRuns[cursor])>=top
                        &&!inset(neighbor.material(cursor),palette))continue;
            }
            if(covered&&edge)continue;
            int scene=target.column(index,column);
            boolean crown=ReliefScene.rise(scene)>0 && (i+1==runs.length||ReliefBlocks.column(runs[i+1])!=column);
            boolean liquid=state!=null&&state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock;
            int type=liquid&&state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)?LAVA:
                    liquid&&state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)?WATER:
                    state!=null&&state.is(net.minecraft.tags.BlockTags.LEAVES)?LEAVES:SOLID;
            target.light=faceLight(crown?ReliefScene.topLight(scene):ReliefScene.groundLight(scene),surface.cells[index],type);
            int rgb=type==WATER?waterColor(ReliefScene.rise(scene)==0&&ReliefScene.depth(scene)>0?ReliefScene.depth(scene):top-bottom):
                    type==LAVA?GROUND_COLORS[ReliefGround.LAVA]:inkMaterial(ReliefBlocks.rgb(run),kind);
            // MapColor.PLANT is also used by ripe crops. Only use generic ink
            // for ground cover, not for every block with the same map colour.
            if(state!=null&&state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK))
                material=target.ground[kind==TerrainSurvey.FOREST?ReliefGround.FOREST:ReliefGround.GRASS];
            var topInk=material==null||liquid?null:material.top();
            var sideInk=material==null||liquid?null:material.south();
            int topColor=color(rgb,1),shade=color(rgb,.79);
            if(shaped){
                for(var box:material.outline()){
                    double low=bottom+box.minY,high=Math.min(top,bottom+box.maxY);
                    if(low>=high)continue;
                    double x=blockX+box.minX,right=blockX+box.maxX,z=blockZ+box.minZ,south=blockZ+box.maxZ;
                    face(surface,target,x,right,z,south,high,high,topColor,topInk,false);
                    face(surface,target,x,right,z,south,low,high,shade,sideInk,true);
                }
                continue;
            }
            if(!covered)blockTop(surface,target,blockX,blockZ,top,topColor,topInk);

            if(edge)continue;
            if(neighbor==null){
                // A coarse roof contains no information about what lies underneath.
                boolean precise=surface.fineGround!=null&&surface.fineGround[neighborIndex]!=null;
                double ground=precise||isGround(surface.cells[neighborIndex],null)
                        ?surface.altitude(blockX+.5,blockZ+1,bottom):bottom;
                paintSide(surface,target,blockX,blockZ,Math.max(bottom,ground),top,shade,sideInk);
                continue;
            }
            for(int j=cursor;j<neighborRuns.length&&ReliefBlocks.column(neighborRuns[j])==neighborColumn&&bottom<top;j++){
                int other=neighborRuns[j],otherBottom=ReliefBlocks.bottom(other);
                if(otherBottom>=top)break;
                if(inset(neighbor.material(j),palette))continue;
                paintSide(surface,target,blockX,blockZ,bottom,otherBottom,shade,sideInk);
                bottom=Math.max(bottom,ReliefBlocks.top(other));
            }
            paintSide(surface,target,blockX,blockZ,bottom,top,shade,sideInk);
        }
    }

    private static int firstRun(int[] runs,int column){
        int first=0,last=runs.length;
        while(first<last){
            int mid=(first+last)>>>1;
            if(ReliefBlocks.column(runs[mid])<column)first=mid+1;
            else last=mid;
        }
        return first;
    }

    private static boolean inset(BlockState state,Map<BlockState,InkBlockPalette.Material> palette){
        var material=state==null?null:palette.get(state);
        return material!=null&&!material.outline().isEmpty();
    }

    // On a one-pixel-per-block overview a whole top always covers a single pixel.
    // Use exactly the same depth sample and column owner as the general face rasterizer.
    private static void blockTop(Surface s,Target target,int x,int z,int top,int color,InkBlockPalette.Face ink){
        if(s.cellWidth!=s.step||s.imageWest!=s.originX){
            face(s,target,x,x+1,z,z+1,top,top,color,ink,false);
            return;
        }
        int px=PAD+x-s.originX;
        if(px<target.firstX||px>=target.endX)return;
        double near=s.textureY(z,top);
        int py=(int)Math.ceil(near-.5);
        if(py<0||py>=s.height)return;
        double visibleZ=z+clamp((py+.5-near)/(s.textureY(z+1,top)-near),0,1);
        plot(s,target,px,py,visibleZ-s.originZ,ink==null?color:ink.average(),-2-2*(z-s.originZ));
    }

    private static void paintSide(Surface surface,Target target,int x,int z,double bottom,double top,int color,
                                  InkBlockPalette.Face ink){
        if(bottom<top)face(surface,target,x,x+1,z,z+1,bottom,top,color,ink,true);
    }

    private static void face(Surface surface,Target target,double x,double right,double z,double south,
                             double bottom,double top,int color,InkBlockPalette.Face ink,boolean side){
        double near=surface.textureY(side?south:z,top),far=surface.textureY(south,bottom);
        if(near>surface.height+.5||far<-.5)return;
        double density=surface.density();
        int x0=(int)Math.ceil(surface.textureX(x)-.5),x1=(int)Math.ceil(surface.textureX(right)-.5);
        if(x1==x0&&right>x)x1++;
        x0=Math.max(target.firstX,x0);
        x1=Math.min(target.endX,x1);
        if(x0>=x1)return;
        int y0=(int)Math.ceil(near-.5),y1=(int)Math.ceil(far-.5);
        if(y1==y0&&far>near)y1++;
        y0=Math.max(0,y0);
        y1=Math.min(surface.height,y1);
        int grid=density>=6?8:density>=3?4:2;
        int[] texels=ink==null?null:grid==8?ink.fine():grid==4?ink.closeUp():ink.quadrants();
        for(int py=y0;py<y1;py++){
            double visibleZ=side?south:lerp(z,south,clamp((py+.5-near)/(far-near),0,1));
            int insideZ=(int)Math.floor(Math.min(Math.nextDown(south),visibleZ));
            int owner=-2-2*(insideZ-surface.originZ);
            int row=0;
            if(ink!=null&&density>=2){
                double v=side?-(top-(py+.5-near)/(ELEVATION*density)):Math.min(Math.nextDown(south),visibleZ);
                row=texel(v,grid)*grid;
            }
            for(int px=x0;px<x1;px++){
                int pixel=ink==null?color:density<2?ink.average():
                        texels[row+target.texelX[px]];
                plot(surface,target,px,py,visibleZ-surface.originZ,pixel,owner);
            }
        }
    }

    private static int texel(double coord,int grid){return Math.min(grid-1,(int)((coord-Math.floor(coord))*grid));}

    private static void plot(Surface surface,Target target,int x,int y,double distance,int color,int owner){
        int position=y*surface.width+x;
        if(distance<target.depth[position])return;
        target.depth[position]=(float)distance;
        target.pixels[position]=color;
        if(target.lights!=null)target.lights[position]=target.light;
        surface.owners[position]=owner;
    }

    private static int inkMaterial(int rgb,int groundKind){
        if(rgb==MapColor.GRASS.col)return COLORS[groundKind==TerrainSurvey.FOREST?TerrainSurvey.FOREST:TerrainSurvey.LAND];
        if(rgb==MapColor.PLANT.col)return COLORS[TerrainSurvey.FOREST];
        if(rgb==MapColor.WATER.col)return COLORS[TerrainSurvey.WATER];
        int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
        int gray=(r*3+g*6+b)/10;
        r=(74*r+14*gray+12*228)/100;
        g=(74*g+14*gray+12*226)/100;
        b=(74*b+14*gray+12*216)/100;
        return r<<16|g<<8|b;
    }
    static int inkTexturePixel(int rgb,double shade,boolean foliage){
        // A light paper tint leaves the original texture's hue and contrast legible.
        int r=(92*(rgb>>16&255)+8*228)/100;
        int g=(92*(rgb>>8&255)+8*226)/100;
        int b=(92*(rgb&255)+8*216)/100;
        if(foliage){
            int paper=COLORS[TerrainSurvey.FOREST];
            r=(6*r+4*(paper>>16&255))/10;
            g=(6*g+4*(paper>>8&255))/10;
            b=(6*b+4*(paper&255))/10;
        }
        return color(r<<16|g<<8|b,shade);
    }
    private static boolean land(int sample){return sample!=EMPTY&&TerrainSurvey.kind(sample)!=TerrainSurvey.WATER;}
    private static double lerp(double a,double b,double t){return a+(b-a)*t;}
    private static double clamp(double value,double low,double high){return Math.max(low,Math.min(high,value));}
    private static int color(int rgb,double shade){
        int r=Math.min(255,(int)((rgb>>16&255)*shade)),g=Math.min(255,(int)((rgb>>8&255)*shade)),b=Math.min(255,(int)((rgb&255)*shade));
        return 0xff000000|b<<16|g<<8|r;
    }
}
