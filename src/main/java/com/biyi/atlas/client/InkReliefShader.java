package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** One screen quad for the cached surface, sampled light and two horizon angles. */
@Mod.EventBusSubscriber(modid=BiyiAtlas.MODID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class InkReliefShader {
    private static ShaderInstance shader,voidShader;
    private InkReliefShader(){}

    @SubscribeEvent public static void register(RegisterShadersEvent event){
        shader=null;
        voidShader=null;
        try{
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    new ResourceLocation(BiyiAtlas.MODID,"atlas_void"),DefaultVertexFormat.POSITION_TEX),s->voidShader=s);
        }catch(java.io.IOException error){
            com.mojang.logging.LogUtils.getLogger().warn("Atlas void shader unavailable",error);
        }
        try{
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    new ResourceLocation(BiyiAtlas.MODID,"ink_relief"),DefaultVertexFormat.POSITION_TEX),s->shader=s);
        }catch(java.io.IOException error){
            com.mojang.logging.LogUtils.getLogger().warn("Map shader unavailable, using cached day/night images",error);
        }
    }

    static boolean available(){return shader!=null;}

    static void background(GuiGraphics g,com.biyi.atlas.map.MapViewport camera){
        var current=voidShader;
        if(current==null){
            g.fillGradient(0,0,camera.width(),camera.height(),0xff101928,0xff183336);
            return;
        }
        g.flush();
        var previous=RenderSystem.getShader();
        try{
            RenderSystem.setShader(()->current);
            current.safeGetUniform("Plane").set((float)camera.width(),(float)camera.height(),
                    (float)(camera.centerX()*.07%4096),(float)(camera.centerZ()*.045%4096));
            current.safeGetUniform("Phase").set((net.minecraft.Util.getMillis()%60000L)*.000104719755f);
            quad(g,camera.width(),camera.height());
        }finally{
            if(previous!=null)RenderSystem.setShader(()->previous);
        }
    }

    private static void quad(GuiGraphics g,int width,int height){
        var buffer=Tesselator.getInstance().getBuilder();
        var pose=g.pose().last().pose();
        buffer.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        buffer.vertex(pose,0,0,0).uv(0,0).endVertex();
        buffer.vertex(pose,0,height,0).uv(0,1).endVertex();
        buffer.vertex(pose,width,height,0).uv(1,1).endVertex();
        buffer.vertex(pose,width,0,0).uv(1,0).endVertex();
        BufferUploader.drawWithShader(buffer.end());
    }

    static void draw(GuiGraphics g,ResourceLocation surface,ResourceLocation light,InkReliefRaster.Surface map,double baseY,float darkness,
                     int selected,int growing,float progress,InkFrontiers.Box bounds,com.biyi.atlas.map.InkStyle style){
        var current=shader;
        int width=map.width(),height=map.height();
        var level=Minecraft.getInstance().level;
        if(current==null||level==null){
            g.blit(surface,0,0,width,height,0,0,width,height,width,height);
            return;
        }
        g.flush();
        var previous=RenderSystem.getShader();
        int tex0=RenderSystem.getShaderTexture(0),tex1=RenderSystem.getShaderTexture(1);
        try{
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(()->current);
            RenderSystem.setShaderTexture(0,surface);
            RenderSystem.setShaderTexture(1,light==null?surface:light);
            float angle=level.dimensionType().hasSkyLight()?level.getSunAngle(Minecraft.getInstance().getFrameTime()):0;
            float altitude=Math.max(0,(float)Math.cos(angle));
            float east=-(float)Math.sin(angle);
            float slope=altitude/Math.max(.001f,altitude+Math.abs(east));
            current.safeGetUniform("Sun").set(east,slope,darkness);
            float delta=Minecraft.getInstance().getFrameTime();
            boolean weather=level.dimensionType().hasSkyLight()&&AtlasSettings.weatherSync();
            float phase=(level.getGameTime()%1200+delta)*(float)(Math.PI/600);
            current.safeGetUniform("Weather").set(weather?level.getRainLevel(delta):0f,weather?level.getThunderLevel(delta):0f,phase);
            double scale=1/map.density();
            // The projection origin is common across overview, zoom windows and HUD.
            current.safeGetUniform("MapSpace").set((float)(map.imageWest()-InkReliefRaster.PAD*scale),
                    (float)(map.imageNorth()*InkReliefRaster.DEPTH-map.textureY(map.imageNorth(),baseY)*scale),
                    (float)scale,(float)map.density());
            current.safeGetUniform("Grade").set(style.brightness()/50f,style.contrast()/100f,
                    style.saturation()/100f,style.warmth()/100f);
            current.safeGetUniform("Strength").set(style.equals(com.biyi.atlas.map.InkStyle.ORIGINAL)?0f:style.strength()/100f);
            current.safeGetUniform("Region").set((float)selected,(float)growing,progress,light==null?0f:1f);
            current.safeGetUniform("Bounds").set((float)bounds.x(),(float)bounds.y(),(float)bounds.width(),(float)bounds.height());
            quad(g,width,height);
        }finally{
            RenderSystem.setShaderTexture(0,tex0);
            RenderSystem.setShaderTexture(1,tex1);
            if(previous!=null)RenderSystem.setShader(()->previous);
        }
    }
}
