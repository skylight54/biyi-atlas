package com.biyi.atlas.map;

import net.minecraft.nbt.NbtIo;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.File;

/** 从实际NBT生成离线预览，不修改来源文件。 */
public final class TerrainRasterPreview {
    public static void main(String[] args) throws Exception {
        var data=AtlasMapData.load(NbtIo.readCompressed(new File(args[0]))).terrain();
        BufferedImage image=new BufferedImage(768,768,BufferedImage.TYPE_INT_ARGB);
        var graphics=image.createGraphics();
        graphics.setColor(new java.awt.Color(222,225,218));
        graphics.fillRect(0,0,768,768);
        int originX=args.length>3?Integer.parseInt(args[3]):-20;
        int originZ=args.length>4?Integer.parseInt(args[4]):-20;
        for(int tz=originZ;tz<originZ+6;tz++)for(int tx=originX;tx<originX+6;tx++){
            int[] pixels=TerrainRaster.bake(data,tx,tz);
            BufferedImage tile=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);
            tile.setRGB(0,0,128,128,pixels,0,128);
            graphics.drawImage(tile,(tx-originX)*128,(tz-originZ)*128,null);
        }
        graphics.dispose();
        ImageIO.write(image,"png",new File(args[1]));
        System.out.println("Terrain raster written (offline reference only).");
    }
}
