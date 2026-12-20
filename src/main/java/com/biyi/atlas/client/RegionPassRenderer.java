package com.biyi.atlas.client;

import com.biyi.atlas.map.RegionPass;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import java.util.*;

public final class RegionPassRenderer extends BlockEntityWithoutLevelRenderer {
    public static final class Extension implements IClientItemExtensions {
        private RegionPassRenderer renderer;
        @Override public BlockEntityWithoutLevelRenderer getCustomRenderer(){
            if(renderer==null)renderer=new RegionPassRenderer(Minecraft.getInstance());
            return renderer;
        }
    }
    private RegionPassRenderer(Minecraft mc){super(mc.getBlockEntityRenderDispatcher(),mc.getEntityModels());}
    private static final ResourceLocation DEFAULT=ResourceLocation.fromNamespaceAndPath("biyi_atlas","textures/item/region_license.png");
    private static final LinkedHashMap<String,ResourceLocation> textures=new LinkedHashMap<>(32,.75f,true);
    static ResourceLocation texture(String raw){
        if(raw.isEmpty())return DEFAULT;
        var old=textures.get(raw);
        if(old!=null)return old;
        if(!RegionPass.valid(raw))return DEFAULT;
        byte[] bytes=Base64.getDecoder().decode(raw);
        int size=RegionPass.SIZE;
        var image=new NativeImage(size,size,false);
        var pixel=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int y=0;y<size;y++)for(int x=0;x<size;x++)image.setPixelRGBA(x,y,pixel.getInt());
        var manager=Minecraft.getInstance().getTextureManager();
        var id=manager.register("atlas_pass",new DynamicTexture(image));
        textures.put(raw,id);
        if(textures.size()>64)manager.release(textures.remove(textures.keySet().iterator().next()));
        return id;
    }
    @Override public void renderByItem(ItemStack stack,ItemDisplayContext context,PoseStack pose,
                                      MultiBufferSource buffers,int light,int overlay){
        var texture=texture(stack.hasTag()?stack.getTag().getString("passPixels"):"");
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(texture));
        var mat=pose.last();
        for(int i=0;i<4;i++){
            int x=i==1||i==2?1:0,y=i>=2?1:0;
            out.vertex(mat.pose(),x,y,.5f).color(255,255,255,255).uv(x,1-y).overlayCoords(overlay)
                    .uv2(light).normal(mat.normal(),0,0,1).endVertex();
        }
    }
}
