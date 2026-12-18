package com.biyi.atlas.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Shared map chrome. Colors leave the parchment and model textures to the content renderer. */
final class AtlasMapChrome {
    static final int TEXT=0xfff1e9d5, MUTED=0xffbec7b4, BRASS=0xffdfc18a, JADE=0xffa7c4a4;
    private static final int EDGE=0xff46574b, SURFACE=0xff232e28, RIM=0xff39483d;
    enum Tone { NORMAL, PRIMARY, DANGER }
    private AtlasMapChrome(){}

    static void backdrop(GuiGraphics g,int width,int height){
        g.fillGradient(0,0,width,height,0xff151e1b,0xff202d25);
    }
    static void ribbon(GuiGraphics g,int width,int height){
        g.fillGradient(0,0,width,height,0xff151e1b,0xff202b25);
        g.hLine(0,width-1,height-1,EDGE);
    }
    static void footer(GuiGraphics g,int width,int height,int h){
        g.fill(0,height-h,width,height,0xff1b2620);
        g.hLine(0,width-1,height-h,EDGE);
    }
    static void panel(GuiGraphics g,int x,int y,int w,int h){
        if(w<3||h<3)return;
        g.fill(x+2,y+3,x+w+2,y+h+3,0x690d1a1a);
        g.fill(x,y,x+w,y+h,EDGE);
        g.fillGradient(x+1,y+1,x+w-1,y+h-1,SURFACE,0xff212c26);
    }
    static void rule(GuiGraphics g,int left,int right,int y){
        if(right>left)g.hLine(left,right,y,RIM);
    }
    static void field(GuiGraphics g,EditBox field){
        int x=field.getX(), y=field.getY(), w=field.getWidth(), h=field.getHeight();
        g.fill(x-4,y-1,x+w+3,y+h+1,field.isFocused()?BRASS:EDGE);
        g.fill(x-3,y,x+w+2,y+h,0xff151e1b);
    }
    static void chip(GuiGraphics g,Font font,Component label,int x,int y,int w,int h,
                     boolean enabled,boolean lit,boolean selected,Tone tone){
        if(w<3||h<3)return;
        boolean primary=enabled&&tone==Tone.PRIMARY&&!selected;
        int line=!enabled?RIM:primary||selected?BRASS:lit?0xffb6a27b:EDGE;
        int fill=!enabled?0xff273029:primary?(lit?0xffefdaa9:BRASS):selected||lit?0xff415345:
                tone==Tone.DANGER?0xff47302a:0xff2c3931;
        int text=!enabled?0xff8c988b:primary?0xff202c24:tone==Tone.DANGER?0xffffbeaa:TEXT;
        g.fill(x,y+1,x+w,y+h-1,line);
        g.fill(x+1,y,x+w-1,y+h,line);
        g.fill(x+1,y+1,x+w-1,y+h-1,fill);
        if(selected)g.fill(x+1,y+2,x+3,y+h-2,BRASS);
        String caption=font.plainSubstrByWidth(label.getString(),w-7);
        g.drawString(font,caption,x+(w-font.width(caption))/2,y+(h-8)/2,text,false);
    }
    static void progress(GuiGraphics g,Font font,int width,int height,String text,int percent){
        int w=Math.min(190,width-24),x=(width-w)/2,y=height/2-19;
        panel(g,x,y,w,38);
        g.drawCenteredString(font,font.plainSubstrByWidth(text,w-16),width/2,y+8,TEXT);
        if(percent>=0){
            int bar=w-24;
            g.fill(x+12,y+25,x+12+bar,y+28,RIM);
            g.fill(x+12,y+25,x+12+bar*Math.min(100,percent)/100,y+28,JADE);
        }
    }
    static final class Control extends Button {
        private Tone tone=Tone.NORMAL;
        private boolean selected;
        Control(int x,int y,int w,int h,String label,Runnable press){
            super(x,y,w,h,Component.literal(label),b->press.run(),DEFAULT_NARRATION);
        }
        Control tone(Tone color){tone=color;return this;}
        void selected(boolean value){selected=value;}
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float dt){
            chip(g,Minecraft.getInstance().font,getMessage(),getX(),getY(),getWidth(),getHeight(),
                    active,isHoveredOrFocused(),selected,tone);
        }
    }
}
