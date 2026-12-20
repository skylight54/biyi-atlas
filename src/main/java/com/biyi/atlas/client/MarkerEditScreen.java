package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasPlace;
import com.biyi.atlas.map.AtlasRegion;
import com.biyi.atlas.map.MarkerTags;
import com.biyi.atlas.map.NpcBinding;
import com.biyi.atlas.map.QuestDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.*;
import static com.biyi.atlas.client.AtlasMapChrome.*;

/** Edit a copy until Save. Never invent an elevation for a click on a flat author map. */
final class MarkerEditScreen extends Screen {
    private final EditorAtlasScreen parent;
    private final AtlasPlace source;
    private final List<String> icons=new ArrayList<>(AtlasScreen.PLACEABLE_ICONS);
    private final Map<String,EditBox> fields=new LinkedHashMap<>();
    private String icon,owner,warning="";
    private int left,top,w;
    private boolean label,interactive;
    private Control iconControl,ownerControl,labelControl,interactiveControl;
    private Control modeControl;
    private NpcBinding.Mode mode;
    private QuestDisplay quest;
    MarkerEditScreen(EditorAtlasScreen parent,AtlasPlace source){
        super(Component.literal("编辑"+source.category()));
        this.parent=parent;this.source=source;
        mode=source.binding().mode();
        quest=source.binding().quest();
        for(String custom:CustomIcons.names())if(!icons.contains(custom))icons.add(custom);
        icon=source.icon();owner=source.region();label=source.alwaysLabel();interactive=source.interactive();
    }
    private Control button(int x,int y,int width,String text,Runnable action){
        return addRenderableWidget(new Control(left+x,top+y,width,17,text,action));
    }
    private void input(String key,String initial,int x,int y,int width,int length){
        var old=fields.get(key);
        var box=addRenderableWidget(new EditBox(font,left+x,top+y,width,16,Component.literal(key)));
        box.setMaxLength(Math.max(initial.length(),length));box.setValue(old==null?initial:old.getValue());
        fields.put(key,box);
    }
    private String get(String key){return fields.get(key).getValue().strip();}
    @Override protected void init(){
        w=Math.min(378,width-28);left=(width-w)/2;top=Math.max(1,(height-226)/2);
        int half=(w-6)/2;
        input("名称",source.name(),34,23,w-34-(source.isNpc()?91:0),64);
        if(source.isNpc()){
            modeControl=button(w-86,23,86,"",()->{
                warning="";
                mode=switch(mode){
                    case FIXED -> source.binding().entity()==null?NpcBinding.Mode.STORY:NpcBinding.Mode.FOLLOW;
                    case FOLLOW -> NpcBinding.Mode.STORY;
                    case STORY -> NpcBinding.Mode.FIXED;
                };
                updateMode();
            });
        }
        input("描述",source.description(),34,44,w-34,256);
        input("标签",source.tags(),34,65,w-114,512);
        button(w-75,65,75,"选择 / 新增",()->minecraft.setScreen(new TagLibraryScreen(
                this,parent,get("标签"),value->fields.get("标签").setValue(value))));
        fields.get("标签").setHint(Component.literal("如 商人、任务、锻造"));
        int col=(w-50)/3;
        input("X",Double.toString(source.x()),12,88,col,24);
        input("Y",source.blockY()==null?"":source.blockY().toString(),28+col,88,col,8);
        fields.get("Y").setHint(Component.literal("可空"));
        input("Z",Double.toString(source.z()),44+2*col,88,col,24);
        input("层",Integer.toString(source.layer()),14,110,38,5);
        button(57,109,half-57,"取脚下位置",()->{
            var p=minecraft.player;
            if(!p.level().dimension().location().equals(source.dimension())){warning="当前维度与路标不同";return;}
            fields.get("X").setValue(Double.toString(p.getX()));fields.get("Y").setValue(Integer.toString(p.getBlockY()));
            fields.get("Z").setValue(Double.toString(p.getZ()));owner=null;warning="";
        });
        button(half+6,109,20,"‹",()->cycleIcon(-1));
        iconControl=button(half+29,109,w-half-29,"",()->cycleIcon(1));
        ownerControl=button(0,131,w,"",this::cycleOwner);
        labelControl=button(0,153,half,"",()->label=!label);
        interactiveControl=button(half+6,153,w-half-6,"",()->interactive=!interactive);
        if(source.isNpc()){
            input("剧情",source.binding().condition(),34,177,w-123,120);
            button(w-84,176,84,"任务编排",this::openQuest);
            updateMode();
        }
        button(0,201,half,"取消",this::onClose);
        button(half+6,201,w-half-6,"保存路标",this::save).tone(Tone.PRIMARY);
        for(String k:List.of("X","Z","层"))fields.get(k).setResponder(v->{owner=null;warning="";});
    }
    private void updateMode(){
        modeControl.setMessage(Component.literal(mode.label+" ›"));
        var field=fields.get("剧情");
        field.setHint(Component.literal(quest.source()==QuestDisplay.Source.LEGACY?"原版 tag 或点击任务编排":quest.source().label+" · 附加条件可空"));
        field.visible=field.active=mode==NpcBinding.Mode.STORY;
        if(!field.visible&&getFocused()==field)setFocused(null);
    }
    private void cycleIcon(int delta){
        icon=icons.get(Math.floorMod(icons.indexOf(icon)+delta,icons.size()));
    }
    private void cycleOwner(){
        try{
            var options=new ArrayList<String>();options.add(null);options.add("");
            for(var r:AtlasContent.get().regionsAt(source.dimension(),Integer.parseInt(get("层"))))options.add(r.id());
            owner=options.get((options.indexOf(owner)+1)%options.size());
        }catch(NumberFormatException invalid){warning="地图层需要整数";}
    }
    private String resolveOwner(){
        if(owner!=null)return owner;
        var r=AtlasContent.get().regionInnermostAt(source.dimension(),Integer.parseInt(get("层")),
                Double.parseDouble(get("X")),Double.parseDouble(get("Z")));
        return r==null?"":r.id();
    }
    private void openQuest(){
        openQuest(null);
    }
    void openQuest(QuestDisplay suggested){
        var p=read(true);
        if(p==null)return;
        if(suggested!=null)p=p.bound(new NpcBinding(NpcBinding.Mode.STORY,get("剧情"),source.binding().entity(),suggested));
        minecraft.setScreen(new QuestEditorScreen(this,parent,p,updated->{
            mode=NpcBinding.Mode.STORY;
            quest=updated.quest();
            fields.get("剧情").setValue(updated.condition());
            warning="";
        }));
    }
    private void save(){
        var result=read(false);
        if(result!=null){parent.replacePlace(source,result);onClose();}
    }
    private AtlasPlace read(boolean preview){
        if(!parent.canResume())return null;
        if(!source.equals(AtlasContent.get().placeByKey(source.key()))){warning="路标已改变，请重新打开";return null;}
        if(get("名称").isEmpty()){warning="请填写名称";return null;}
        try{
            double x=Double.parseDouble(get("X")),z=Double.parseDouble(get("Z"));
            int layer=Integer.parseInt(get("层"));
            Integer y=get("Y").isEmpty()?null:Integer.valueOf(get("Y"));
            if(!Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>=30000000||Math.abs(z)>=30000000){
                warning="坐标超出世界范围";return null;
            }
            String key=!preview&&source.markerId().isBlank()?UUID.randomUUID().toString():source.markerId();
            var binding=source.isNpc()?new NpcBinding(mode,get("剧情"),source.binding().entity(),quest):NpcBinding.FIXED;
            if(!preview&&!binding.valid()){warning=mode==NpcBinding.Mode.STORY?"请检查剧情条件和任务来源":"请先扫描绑定实体";return null;}
            return new AtlasPlace(get("名称"),source.type(),source.dimension(),layer,resolveOwner(),x,z,
                    icon,source.rgb(),get("描述"),label,interactive,key,String.join("、",MarkerTags.split(get("标签"))),y,binding);
        }catch(NumberFormatException invalid){warning="请检查坐标，Y 和地图层需为整数";return null;}
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        backdrop(g,width,height);panel(g,left-9,top,w+18,225);
        g.drawString(font,title,left,top+7,BRASS,false);
        if(!warning.isEmpty())g.drawString(font,font.plainSubstrByWidth(warning,w-86),left+63,top+7,0xffff9679,false);
        int i=0;
        for(var field:fields.entrySet()){
            EditBox box=field.getValue();
            if(!box.visible)continue;
            g.drawString(font,field.getKey(),i++<3||field.getKey().equals("剧情")?left:box.getX()-12,box.getY()+4,MUTED,false);
        }
        if(!AtlasMapSymbols.marker(g,icon,left+w-16,top+3,16))g.blit(AtlasScreen.iconTexture(icon),left+w-16,top+3,16,16,0f,0f,32,32,32,32);
        iconControl.setMessage(Component.literal("图标 "+icon+" ›"));
        String ownerName="坐标待确认";
        try{
            String id=resolveOwner();
            AtlasRegion r=id.isEmpty()?null:AtlasContent.get().regionById(id);
            ownerName=r!=null?r.name():id.isEmpty()?"未归属":id;
        }catch(NumberFormatException ignored){}
        ownerControl.setMessage(Component.literal("所属区域 · "+(owner==null?"自动 / ":"")+ownerName+" ›"));
        labelControl.setMessage(Component.literal("常显名称 · "+(label?"开":"关")));
        interactiveControl.setMessage(Component.literal("玩家可交互 · "+(interactive?"是":"否")));
        if(mode!=NpcBinding.Mode.STORY){
            String hint=mode==NpcBinding.Mode.FOLLOW?"跟随实体 · CNPC 自动关联 · 离线隐藏":
                    source.isNpc()&&source.binding().entity()==null?"手绘 NPC · 扫描附近或魔杖标记可启用实体跟随":
                    source.isNpc()?"固定位置 · CNPC 自动关联 · 剧情驱动可覆盖":
                    "修改位置后自动归属 · Y 为世界高度，层为地图层";
            g.drawString(font,font.plainSubstrByWidth(hint,source.isNpc()?w-92:w),left,top+181,MUTED,false);
        }
        super.render(g,mx,my,delta);
    }
    @Override public void tick(){if(!parent.canResume())AtlasScreen.open();else fields.values().forEach(EditBox::tick);}
    @Override public void onClose(){if(parent.canResume())minecraft.setScreen(parent);else AtlasScreen.open();}
    @Override public boolean isPauseScreen(){return false;}
}
