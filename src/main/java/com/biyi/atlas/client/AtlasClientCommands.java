package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** 作者工作台、地形发布、工程导出及 NPC 扫描的本地命令。 */
@Mod.EventBusSubscriber(modid = BiyiAtlas.MODID, value = Dist.CLIENT)
public final class AtlasClientCommands {

    private AtlasClientCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("biyi_atlas_local")
                .then(Commands.literal("export_project").then(Commands.argument("name",StringArgumentType.word()).executes(c->{
                    return com.biyi.atlas.net.PublishClient.exportProject(StringArgumentType.getString(c,"name"),false)?1:0;
                })))
                .then(Commands.literal("preview_reveal").then(Commands.argument("id",StringArgumentType.string())
                        .executes(context->{
                            String id=StringArgumentType.getString(context,"id");
                            if(!AtlasAuthoring.allowed()){say("需要作者权限");return 0;}
                            if(com.biyi.atlas.map.AtlasContent.get().regionById(id)==null||!AtlasVisibility.regionVisible(id)||!AtlasUnlocks.isVisible(id)){say("请先选择已解锁的有效区域");return 0;}
                            AtlasUnlockReveal.announce(id);say("已排队预览解锁演出，不改解锁账本");return 1;
                        })))
                .then(Commands.literal("prepare_area").then(Commands.argument("id",StringArgumentType.string())
                        .executes(context->{say(AtlasMapSession.prepare(StringArgumentType.getString(context,"id")));return 1;})))
                .then(Commands.literal("cancel_prepare").executes(context->{com.biyi.atlas.net.AreaTerrainMessage.cancelPrepare();return 1;}))
                .then(Commands.literal("publish_area").then(Commands.argument("id",StringArgumentType.string())
                        .executes(context->{say(AtlasMapSession.publish(StringArgumentType.getString(context,"id")));return 1;})))
                .then(Commands.literal("load_area").then(Commands.argument("id",StringArgumentType.string())
                        .executes(context->{var area=com.biyi.atlas.map.AtlasContent.get().regionById(StringArgumentType.getString(context,"id"));
                            if(area!=null&&area.mapArea()&&AtlasUnlocks.isVisible(area.id())){AtlasMapSession.select(area);say("已切换区域："+area.name());}return 1;})))
                .then(Commands.literal("resurvey").executes(context -> {
                    say(TerrainSurveyor.refreshNearby());
                    return 1;
                }))
                .then(Commands.literal("author")
                        .executes(context -> {
                            if (!AtlasAuthoring.allowed()) {
                            context.getSource().sendFailure(net.minecraft.network.chat.Component.literal(
                                    "[避役图志] 你没有内容编辑权限（服务端判定），无法进入作者模式"));
                            return 0;
                        }
                        AtlasScreen.openAuthor();
                            return 1;
                        }))
                .then(Commands.literal("verify")
                        .executes(context -> {
                            // 存档一致性体检：只报不改（规则见 AtlasValidator）
                            com.biyi.atlas.map.AtlasValidator.Report report =
                                    com.biyi.atlas.map.AtlasValidator.run();
                            com.biyi.atlas.map.AtlasContent content = com.biyi.atlas.map.AtlasContent.get();
                            say("存档版本：文件 V" + content.dataVersion() + " · 区域 schema V"
                                    + content.regionsSchema()
                                    + (content.isReadOnly() ? "（只读保护）" : ""));
                            say("一致性体检：" + report.summary());
                            int shown = 0;
                            for (com.biyi.atlas.map.AtlasValidator.Finding finding : report.findings()) {
                                if (shown++ >= 8) {
                                    say("… 其余问题见日志（共 " + report.findings().size() + " 项）");
                                    break;
                                }
                                say("[" + finding.ruleId() + "] " + finding.message()
                                        + (finding.refs().isEmpty() ? "" : " → "
                                                + String.join(", ", finding.refs())));
                            }
                            org.slf4j.LoggerFactory.getLogger("BiyiAtlas")
                                    .info("[BiyiAtlas] validator report:\n{}", report.render());
                            return report.hasErrors() ? 0 : 1;
                        }))
                .then(Commands.literal("npc")
                        .executes(context -> {
                            say(NpcScanner.scan(128));
                            return 1;
                        })
                        .then(Commands.argument("radius", IntegerArgumentType.integer(8, 512))
                                .executes(context -> {
                                    say(NpcScanner.scan(IntegerArgumentType.getInteger(context, "radius")));
                                    return 1;
                                }))));
    }

    private static void say(String text) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal("[避役图志] " + text), false);
        }
    }
}
