package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opt-in isolated Forge client. Never compiled into the production build. */
@Mod.EventBusSubscriber(modid=BiyiAtlas.MODID,value=Dist.CLIENT)
public final class SurveyClientCheck {
    static int phase, ticks;
    static long opened,first,previous;
    static final java.util.ArrayList<Long> frames=new java.util.ArrayList<>();

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if(event.phase!=TickEvent.Phase.END || phase!=3)return;
        long now=System.nanoTime();
        if(ticks>=100 && ticks<200 && previous!=0)frames.add(now-previous);
        previous=now;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) throws Exception {
        if(e.phase!=TickEvent.Phase.END || !Boolean.getBoolean("atlas.survey.qa"))return;
        var mc=Minecraft.getInstance();
        if(phase==0 && mc.screen instanceof TitleScreen){
            phase++;
            mc.createWorldOpenFlows().createFreshLevel("SurveyQA-"+System.currentTimeMillis(),new LevelSettings("SurveyQA",GameType.CREATIVE,false,
                    Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT),new WorldOptions(4104,false,false),
                    reg->reg.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        }else if(phase==1 && mc.player!=null && AtlasAuthoring.confirmed()){
            phase++;
            var server=mc.getSingleplayerServer();
            server.execute(()->{
                var level=server.overworld();
                var player=server.getPlayerList().getPlayers().get(0);
                player.teleportTo(-1,76,-1);
                for(int z=-6;z<5;z++)for(int x=-9;x<8;x++)
                    level.setBlockAndUpdate(new BlockPos(x,70,z),Blocks.BRICKS.defaultBlockState());
            });
        }else if(phase==2 && mc.level!=null && mc.level.getBlockState(new BlockPos(-1,70,-1)).is(Blocks.BRICKS)){
            AtlasScreen.openForMapKey();
            if(!(mc.screen instanceof EditorAtlasScreen))throw new AssertionError("expected author");
            field("drawerOpen").setBoolean(mc.screen,false);
            var rebuild=AtlasScreen.class.getDeclaredMethod("rebuildButtons");rebuild.setAccessible(true);rebuild.invoke(mc.screen);
            field("journeyUnderlay").setBoolean(mc.screen,true);
            field("centerX").setDouble(mc.screen,0);field("centerZ").setDouble(mc.screen,0);
            field("pixelsPerBlock").setDouble(mc.screen,4);
            opened=System.nanoTime();phase++;
        }else if(phase==3){
            var ref=(EditorSurfaceReference)field("surfaceReference").get(mc.screen);
            if(ref!=null && ref.visibleAt(-1,-1) && first==0)first=System.nanoTime()-opened;
            if(++ticks==80){
                var screen=(AtlasScreen)mc.screen;
                var tool=field("tool");
                for(var t:tool.getType().getEnumConstants())if(t.toString().equals("RECT"))tool.set(screen,t);
                var v=screen.viewport();
                screen.mouseClicked(v.screenX(-9),v.screenY(-6),1);
                screen.mouseClicked(v.screenX(8),v.screenY(5),1);
                if(!field("hasRect").getBoolean(screen))throw new AssertionError("rectangle was not selected");
            }
            if(ticks==90)capture(mc,"roof-4x.png");
            if(ticks>=100 && ticks<200){
                field("centerX").setDouble(mc.screen,Math.sin(ticks*.4)*42);
                field("pixelsPerBlock").setDouble(mc.screen,2);
            }
            if(ticks==200)field("centerX").setDouble(mc.screen,0);
            if(ticks==260){
                if(first==0||ref==null||!ref.visibleAt(-1,-1))throw new AssertionError("no native coverage");
                capture(mc,"roof-2x.png");
                java.util.Collections.sort(frames);
                System.out.println("SURVEY_CLIENT firstCoverageMs="+first/1e6+" panFrameP95Ms="+frames.get(frames.size()*95/100)/1e6
                        +" frames="+frames.size());
                phase++; mc.stop();
            }
        }
    }
    static java.lang.reflect.Field field(String key) throws Exception {
        var field=AtlasScreen.class.getDeclaredField(key);field.setAccessible(true);return field;
    }
    static void capture(Minecraft mc,String name) throws Exception {
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(new java.io.File(mc.gameDirectory,name));
        }
    }
}
