package com.biyi.atlas.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import com.biyi.atlas.map.MapStroke;
import java.util.Set;

/** 与纸面一致的细墨地标符号；自定义图标仍使用作者原图。 */
final class AtlasMapSymbols {
    private static final int INK=0xFF52615A,PAPER=0xECE8E8DA,RED=0xFF9D6259;
    private static final Set<String> BUILTIN=Set.of("npc","town","village","dungeon","ruins","ruin","danger","camp","quest","shop","portal","pin","flag","tree","forest","mountain","bridge","gate","teleport","shrine","tower",
            "quest_offer","quest_active","quest_ready","quest_done");
    private static void line(GuiGraphics g,double x,double y,double a,double b,int color){
        for(var r:MapStroke.spans(x,y,a,b,1,-10000,-10000,10000,10000))AtlasUiTheme.rect(g,r.left(),r.top(),r.right()-r.left(),1,color);
    }
    private static void path(GuiGraphics g,int color,double... p){for(int i=0;i+3<p.length;i+=2)line(g,p[i],p[i+1],p[i+2],p[i+3],color);}
    static boolean marker(GuiGraphics g,String id,int x,int y,int size){
        if(!BUILTIN.contains(id))return false;
        var pose=g.pose();pose.pushPose();pose.translate(x,y,0);pose.scale(size/20f,size/20f,1);
        if(id.startsWith("quest_")){
            QuestGlyph.draw(g,id);
            pose.popPose();return true;
        }
        // 小幅留白的菱形纸印，不使用亮色贴纸或厚边框。
        for(int row=1;row<19;row++){int half=9-Math.abs(row-10);if(half>0)AtlasUiTheme.rect(g,10-half,row,half*2,1,PAPER);}
        path(g,0x9A87958B,10,1,19,10,10,19,1,10,10,1);
        switch(id){
            case "npc"->{path(g,INK,7,14,7,12,10,11,13,12,13,14);path(g,RED,8,6,12,6,12,9,8,9,8,6);}
            case "town","village","shop","gate","tower"->{path(g,INK,5,9,10,5,15,9,5,9,5,14,15,14,15,9);path(g,INK,9,14,9,11,11,11,11,14);}
            case "dungeon","ruins","ruin"->{path(g,INK,5,14,5,8,8,6,12,6,15,8,15,14,5,14);path(g,INK,8,14,8,10,10,8,12,10,12,14);}
            case "danger"->{path(g,RED,10,4,4,15,16,15,10,4);path(g,RED,10,8,10,11);AtlasUiTheme.rect(g,10,13,1,1,RED);}
            case "mountain"->{path(g,INK,4,14,8,6,12,14,16,14,12,7,10,10);path(g,INK,7,9,8,10,9,9);}
            case "tree","forest"->{path(g,INK,10,5,5,12,15,12,10,5);path(g,INK,10,12,10,16);}
            case "bridge"->{path(g,INK,4,13,6,9,14,9,16,13);path(g,INK,5,13,15,13,15,15);}
            case "flag"->{path(g,RED,7,15,7,5,14,6,12,9,7,9);}
            case "quest"->{path(g,RED,7,7,7,5,13,5,13,8,10,10,10,12);AtlasUiTheme.rect(g,9,14,2,2,RED);}
            case "camp"->{path(g,INK,4,14,10,5,16,14,4,14,10,5);path(g,INK,8,14,10,10,12,14);}
            case "portal","teleport","shrine"->{path(g,INK,6,15,6,6,14,6,14,15);path(g,RED,10,8,8,11,10,14,12,11,10,8);}
            default->{path(g,RED,10,5,6,9,10,15,14,9,10,5);AtlasUiTheme.rect(g,9,8,2,2,RED);}
        }
        pose.popPose();return true;
    }
    /** A single resident 80x20 atlas, one blit per visible quest even in a crowded town. */
    private static final class QuestGlyph {
        private static final ResourceLocation SHEET=build();
        private static ResourceLocation build(){
            var sheet=new com.mojang.blaze3d.platform.NativeImage(80,20,true);
            for(var stage:com.biyi.atlas.map.QuestDisplay.Stage.values()){
                int rgb=stage.color;
                int accent=0xff000000|((rgb&255)<<16)|(rgb&0xff00)|(rgb>>>16);
                for(int y=0;y<20;y++)for(int x=0;x<20;x++){
                    int edge=Math.min(Math.min(x,19-x)-1,Math.min(y,19-y));
                    int diagonal=Math.min(x,19-x)+Math.min(y,19-y)-7;
                    int depth=Math.min(edge,(diagonal+2)/2-1);
                    int color=diagonal<0||depth<0?0:depth==0?0xff282610:depth==1?accent:0xff363018;
                    boolean ink=switch(stage){
                        case AVAILABLE -> x>=9&&x<=11&&(y>=4&&y<=11||y>=14&&y<=15);
                        case ACTIVE -> x>=6&&x<8&&y>=5&&y<16||x>=8&&x<14&&y>=5&&y<10||x>=13&&x<16&&y>=7&&y<12;
                        case READY -> x>=6&&x<=13&&y>=5&&y<=6||x>=12&&x<=14&&y>=6&&y<=10
                                ||x>=5&&x<=6&&y>=6&&y<=8||x>=9&&x<=13&&y>=10&&y<=11
                                ||x>=9&&x<=10&&(y==12||y==14||y==15);
                        case DONE -> x>=5&&x<=9&&Math.abs(y-x-5)<=1||x>=9&&x<=15&&Math.abs(y-14+(x-9)*1.33)<=1.4;
                    };
                    sheet.setPixelRGBA(stage.ordinal()*20+x,y,ink?accent:color);
                }
            }
            return net.minecraft.client.Minecraft.getInstance().getTextureManager().register("atlas_quest",
                    new net.minecraft.client.renderer.texture.DynamicTexture(sheet));
        }
        static void draw(GuiGraphics g,String icon){
            int u=switch(icon){case "quest_offer"->0;case "quest_active"->20;case "quest_ready"->40;default->60;};
            g.blit(SHEET,0,0,20,20,(float)u,0f,20,20,80,20);
        }
    }
    static void player(GuiGraphics g,int x,int y,float yaw,ResourceLocation skin){
        // 朝向环与玩家头像分别绘制，头像始终朝正，避免仅靠一支箭头辨认自己。
        var pose=g.pose();pose.pushPose();pose.translate(x,y,3);
        for(int row=-9;row<=9;row++){int half=(int)Math.floor(Math.sqrt(81-row*row));AtlasUiTheme.rect(g,-half,row,2*half+1,1,PAPER);}
        for(int i=0;i<24;i++){double a=i*Math.PI/12,b=(i+1)*Math.PI/12;line(g,Math.cos(a)*9,Math.sin(a)*9,Math.cos(b)*9,Math.sin(b)*9,INK);}
        pose.pushPose();pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(yaw+180));
        path(g,RED,-4,-10,0,-15,4,-10);pose.popPose();
        g.blit(skin,-5,-5,10,10,8,8,8,8,64,64);g.blit(skin,-5,-5,10,10,40,8,8,8,64,64);
        pose.popPose();
    }
}
