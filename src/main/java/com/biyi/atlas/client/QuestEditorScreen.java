package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import com.biyi.atlas.map.QuestDisplay.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.*;
import java.util.function.Consumer;
import static com.biyi.atlas.client.AtlasMapChrome.*;

/** Draft nested inside the marker editor. Applying this dialog does not publish anything. */
final class QuestEditorScreen extends Screen {
    private final MarkerEditScreen parent;
    private final EditorAtlasScreen editor;
    private final AtlasPlace poi;
    private final Consumer<NpcBinding> apply;
    private final ArrayList<String> terms=new ArrayList<>();
    private final SortedMap<Integer,String> tagChoices=new TreeMap<>();
    private final List<Style> styles;
    private Source source;
    private Gate gate;
    private final Set<Integer> required=new LinkedHashSet<>();
    private int tab,scroll,x,y,w,h,limit,capacity;
    private String number,prefix,query="",candidate="",warning="";
    private boolean negative;
    private final List<EditBox> inputs=new ArrayList<>();
    private final Map<Integer,EditBox> colors=new HashMap<>();
    QuestEditorScreen(MarkerEditScreen parent,EditorAtlasScreen editor,AtlasPlace poi,Consumer<NpcBinding> apply){
        super(Component.literal("任务编排"));
        this.parent=parent;this.editor=editor;this.poi=poi;this.apply=apply;
        var q=poi.binding().quest();source=q.source();prefix=q.prefix();number=q.id()<0?"":String.valueOf(q.id());
        styles=new ArrayList<>(q.styles());gate=q.gate();required.addAll(q.prerequisites());
        for(String part:poi.binding().condition().split("[,，、]"))if(!part.isBlank())terms.add(part.strip());
    }
    private Control button(int left,int top,int size,String text,Runnable action){
        return addRenderableWidget(new Control(x+left,y+top,size,17,text,action));
    }
    private EditBox input(int left,int top,int size,int length,String value,String hint,Consumer<String> change){
        var box=addRenderableWidget(new EditBox(font,x+left,y+top,size,15,Component.literal(hint)));
        box.setMaxLength(length);box.setValue(value);box.setHint(Component.literal(hint));box.setResponder(change);
        inputs.add(box);return box;
    }
    private void show(int next){
        if(!readColors())return;
        warning="";scroll=0;tab=next;rebuildWidgets();
    }
    @Override protected void init(){
        w=Math.min(440,width-14);h=Math.min(294,height-10);x=(width-w)/2;y=(height-h)/2;
        inputs.clear();colors.clear();limit=0;
        String[] sections={"任务来源","前置任务","附加条件","阶段样式"};
        int[] tabs={0,5,1,2};
        for(int i=0;i<sections.length;i++){
            int j=tabs[i];
            button(9+i*((w-15)/4),25,(w-27)/4,sections[i],()->{query="";show(j);}).selected(tab==j);
        }
        if(tab==0)sources();
        else if(tab==1)conditions();
        else if(tab==2)appearance();
        else if(tab==5)requirements();
        else catalog();
        if(tab<3||tab==5){
            int size=(w-24)/3;
            button(9,h-25,size,"取消",this::onClose);
            button(12+size,h-25,size,"模拟预览",()->commit(true));
            button(15+size*2,h-25,size,"应用编排",()->commit(false)).tone(Tone.PRIMARY);
        }else button(9,h-25,w-18,tab==4?"返回条件":"返回来源",()->show(tab==4?1:0));
    }
    private void sources(){
        int size=(w-18)/4;
        for(var item:Source.values()){
            button(9+item.ordinal()*size,51,size-2,item.label,()->{
                source=item;warning="";rebuildWidgets();
            }).selected(item==source);
        }
        if(source==Source.LEGACY)return;
        if(source!=Source.TAG){
            input(70,80,w-159,10,number,"任务 ID",v->number=v);
            button(w-82,79,72,"选择任务",()->{query="";show(3);});
        }
        if(source!=Source.CNPC){
            input(70,119,w-159,54,prefix,"如 adam",v->prefix=v);
            if(source==Source.DUAL)button(w-82,118,72,"自动命名",()->{
                if(id()<0){warning="请先选择 CNPC 任务";return;}
                prefix="cnpc_"+id();warning="";rebuildWidgets();
            });
        }
    }
    private void chooseTag(){
        var choices=new TreeSet<String>();
        for(var place:AtlasContent.get().places()){
            if(!place.isNpc())continue;
            for(var term:place.binding().condition().split("[,，、]")){
                if(!term.isBlank())choices.add(term.strip().replaceFirst("^!",""));
            }
            addProgressTags(choices,place.binding().quest().prefix());
        }
        addProgressTags(choices,prefix.strip());
        tagChoices.clear();
        for(var tag:choices)tagChoices.put(tagChoices.size()+1,tag);
        query="";show(4);
    }
    private static void addProgressTags(Set<String> choices,String name){
        if(QuestDisplay.validPrefix(name))for(String suffix:List.of("_start","_ready","_done"))choices.add(name+suffix);
    }
    private void conditions(){
        button(9,52,53,negative?"不持有":"持有",()->{negative=!negative;rebuildWidgets();});
        input(67,53,w-198,64,candidate,"玩家 Tag 名",v->candidate=v);
        button(w-127,52,58,"已有 Tag ▾",this::chooseTag);
        button(w-65,52,56,"添加条件",()->{
            String tag=candidate.strip();
            if(!tag.matches("[a-zA-Z0-9_.+-]{1,64}")){warning="名称限英文、数字、点、加号、短横线及下划线";return;}
            if(terms.contains(tag)||terms.contains("!"+tag)){warning="此条件已存在，可直接点击切换";return;}
            terms.add((negative?"!":"")+tag);candidate="";warning="";scroll=Math.max(0,terms.size()-capacity);rebuildWidgets();
        });
        capacity=Math.max(1,(h-131)/20);limit=Math.max(0,terms.size()-capacity);scroll=Math.min(scroll,limit);
        for(int i=scroll;i<terms.size()&&i<scroll+capacity;i++){
            int idx=i,py=88+(i-scroll)*20;String term=terms.get(i);boolean absent=term.startsWith("!");
            button(9,py,53,absent?"不持有":"持有",()->{
                terms.set(idx,absent?term.substring(1):"!"+term);rebuildWidgets();
            }).selected(!absent);
            button(w-49,py,40,"删除",()->{terms.remove(idx);warning="";rebuildWidgets();});
        }
    }
    private void stagePreset(Stage only){
        if(!readColors())return;
        for(var stage:Stage.values()){
            var old=styles.get(stage.ordinal());
            styles.set(stage.ordinal(),new Style(only==null||only==stage,old.icon(),old.color()));
        }
        rebuildWidgets();
    }
    private int styleGap(){return Math.max(18,Math.min(33,(h-(h>=207?130:106))/4));}
    private void appearance(){
        int gap=styleGap();
        int size=(w-24)/3;
        if(source!=Source.LEGACY&&h>=207){
            button(9,h-62,size,"仅接取点",()->stagePreset(Stage.AVAILABLE));
            button(12+size,h-62,size,"仅交付点",()->stagePreset(Stage.READY));
            button(15+2*size,h-62,size,"全阶段显示",()->stagePreset(null));
        }
        for(var stage:Stage.values()){
            int idx=stage.ordinal(),py=65+idx*gap;
            var s=styles.get(idx);
            button(68,py,42,s.visible()?"显示":"隐藏",()->{
                if(!readColors())return;
                styles.set(idx,new Style(!s.visible(),s.icon(),styles.get(idx).color()));rebuildWidgets();
            }).selected(s.visible());
            if(stage==Stage.DONE)continue;
            var ids=List.of(stage.icon,"","npc","flag","portal","shop","tower","camp","quest");
            var names=List.of("阶段图标","原图标","人物","旗帜","传送门","商店","哨塔","营地","问号");
            int current=ids.indexOf(s.icon());
            button(114,py,w-238,(current<0?s.icon():names.get(current))+" ›",()->{
                if(!readColors())return;
                styles.set(idx,new Style(s.visible(),ids.get((current+1)%ids.size()),styles.get(idx).color()));rebuildWidgets();
            });
            colors.put(idx,input(w-118,py+1,63,7,s.color()==null?"":String.format(Locale.ROOT,"%06X",s.color()),"继承",v->{}));
            button(w-50,py,41,"还原",()->{
                colors.get(idx).setValue("");if(!readColors())return;
                styles.set(idx,QuestDisplay.DEFAULTS.get(idx));rebuildWidgets();
            });
        }
    }
    private boolean readColors(){
        for(var entry:colors.entrySet()){
            String text=entry.getValue().getValue().strip().replaceFirst("^#","");
            if(!text.isEmpty()&&!text.matches("[A-Fa-f0-9]{6}")){warning="请输入六位 RGB 或留空继承标签";return false;}
            int idx=entry.getKey();var s=styles.get(idx);
            styles.set(idx,new Style(s.visible(),s.icon(),text.isEmpty()?null:Integer.valueOf(text,16)));
        }
        warning="";return true;
    }
    private boolean cnpc(){return source==Source.CNPC||source==Source.DUAL;}
    private boolean manual(){return gate==Gate.ALL||gate==Gate.ANY;}
    private void requirements(){
        if(!cnpc()||id()<0)return;
        int size=(w-15)/4;
        for(var option:Gate.values()){
            button(9+option.ordinal()*size,49,size-3,option.label,()->{
                gate=option;scroll=0;warning="";query="";rebuildWidgets();
            }).selected(option==gate);
        }
        if(manual()){
            input(11,74,w-80,80,query,"搜索前置任务名或 ID",v->{query=v;scroll=0;});
            button(w-63,73,54,"清空",()->{required.clear();warning="";rebuildWidgets();});
        }
        capacity=Math.max(1,(h-152-(!manual()&&h>=204&&PlayerMarkers.nextQuest.containsKey(id())?19:0))/19);
    }
    private List<Integer> parents(){
        return PlayerMarkers.incoming.getOrDefault(id(),List.of());
    }
    private List<Integer> choices(){
        if(gate==Gate.NONE)return List.of();
        if(gate==Gate.AUTO)return parents();
        var ids=new TreeSet<>(required);
        ids.addAll(PlayerMarkers.quests.keySet());
        String key=query.strip().toLowerCase(Locale.ROOT);
        return ids.stream().filter(n->n!=id()&&("#"+n+" "+PlayerMarkers.quests.getOrDefault(n,""))
                .toLowerCase(Locale.ROOT).contains(key)).toList();
    }
    private String renderRequirements(GuiGraphics g,int mx,int my){
        if(!cnpc()||id()<0){
            text(g,"请先选择 CNPC 或双源任务。",10,65,TEXT);
            text(g,"Tag 附加条件控制整个路标的可见性。",10,85,MUTED);
            return "";
        }
        var list=choices();limit=Math.max(0,list.size()-capacity);scroll=Math.min(scroll,limit);
        if(!manual())text(g,gate==Gate.NONE?"不额外限制可接取阶段":parents().isEmpty()?
                "未找到直接前置，可手动选择":"从 CNPC 后续任务反查 · 任一前置完成即可",10,77,MUTED);
        Integer next=PlayerMarkers.nextQuest.get(id());
        String caption=manual()?"已选 "+required.size():gate.label;
        String chain="当前 #"+id()+"  "+PlayerMarkers.quests.getOrDefault(id(),"");
        text(g,font.plainSubstrByWidth(chain,w-106),10,96,BRASS);
        text(g,caption,w-87,96,BRASS);
        if(!manual()&&next!=null&&h>=204){
            text(g,"后续 #"+next+"  "+PlayerMarkers.quests.getOrDefault(next,""),10,h-57,BRASS);
        }
        for(int i=scroll;i<list.size()&&i<scroll+capacity;i++){
            int py=110+(i-scroll)*19,n=list.get(i);
            boolean checked=!manual()||required.contains(n);
            if(checked||mx>=x+8&&mx<x+w-8&&my>=y+py&&my<y+py+18)
                g.fill(x+8,y+py,x+w-8,y+py+18,checked?0xff425950:0xff354849);
            text(g,(checked?"[+] ":"[  ] ")+"#"+n+"  "+PlayerMarkers.quests.getOrDefault(n,"目录中缺失"),12,py+5,checked?JADE:TEXT);
        }
        return "只限制可接取 · 不改变 CNPC 进度"+(manual()?" · 点击选择或取消":"");
    }
    private void catalog(){
        input(11,52,w-22,80,query,tab==4?"搜索工程内玩家 Tag":"搜索 CNPC 名称或任务 ID",v->{query=v;scroll=0;});
        capacity=Math.max(1,(h-120)/19);
    }
    private List<Map.Entry<Integer,String>> matches(){
        return (tab==4?tagChoices:PlayerMarkers.quests).entrySet().stream().filter(e->(e.getKey()+" "+e.getValue())
                .toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT))).toList();
    }
    private int id(){
        try{return Integer.parseInt(number.strip());}catch(Exception ex){return -1;}
    }
    private void commit(boolean trial){
        if(!readColors()||!editor.canResume())return;
        if(cnpc()&&manual()&&(required.isEmpty()||required.contains(id()))){
            warning="请选择前置任务，不能选择当前任务本身";return;
        }
        var q=new QuestDisplay(source,id(),prefix,styles,cnpc()?gate:Gate.AUTO,
                cnpc()&&manual()?List.copyOf(required):List.of());
        if(q.usesCnpc()&&id()<0){warning="请填写有效的 CNPC 任务 ID";return;}
        if(!q.valid()){warning="请检查原版 Tag 前缀";return;}
        var b=new NpcBinding(NpcBinding.Mode.STORY,String.join(",",terms),poi.binding().entity(),q);
        if(!b.valid()){warning="请添加条件或选择来源，条件总长限 120 字";return;}
        if(trial)minecraft.setScreen(new QuestSimulationScreen(this,editor,poi.bound(b)));
        else{apply.accept(b);onClose();}
    }
    private void text(GuiGraphics g,String label,int left,int top,int color){
        g.drawString(font,font.plainSubstrByWidth(label,w-left-9),x+left,y+top,color,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        backdrop(g,width,height);panel(g,x,y,w,h);
        text(g,"任务编排  /  "+poi.name(),10,9,BRASS);
        String hint="";
        if(tab==0){
            if(source==Source.LEGACY){
                text(g,"仅使用原版玩家 Tag 控制此 NPC 是否出现。",10,85,TEXT);
                text(g,"在「附加条件」选择持有或不持有。",10,104,MUTED);
                text(g,"需要区分四个阶段时，选择任务进度来源。",10,123,MUTED);
            }else{
                if(source!=Source.TAG){
                    text(g,"CNPC ID",10,84,MUTED);
                    boolean missing=id()>=0&&PlayerMarkers.questStatus.equals("已连接")&&!PlayerMarkers.quests.containsKey(id());
                    text(g,PlayerMarkers.questStatus+" · "+PlayerMarkers.quests.getOrDefault(id(),missing?"目录无此任务，玩家端将隐藏":"可手填其他整合包的 ID"),10,101,missing?0xffff9579:JADE);
                }
                if(source!=Source.CNPC){
                    text(g,"Tag 前缀",10,123,MUTED);
                    text(g,"进度后缀   _start   /   _ready   /   _done",10,140,MUTED);
                }
                text(g,switch(source){
                    case DUAL->"优先读取 CNPC，未安装时使用原版 Tag。";
                    case CNPC->"仅从 CNPC 读取，找不到任务时隐藏。";
                    default->"无进度标签时视为可接，可在附加条件限制。";
                },10,162,TEXT);
            }
            hint="应用后还需在属性页保存路标";
        }else if(tab==5){
            hint=renderRequirements(g,mx,my);
        }else if(tab==1){
            text(g,"须全部满足 · "+terms.size()+" 项 · 点条件左侧切换",10,74,MUTED);
            for(int i=scroll;i<terms.size()&&i<scroll+capacity;i++){
                String t=terms.get(i).replaceFirst("^!","");
                text(g,font.plainSubstrByWidth(t,w-130),69,92+(i-scroll)*20,TEXT);
            }
            hint="附加条件未满足时隐藏整个路标 · 前置任务只影响接取";
        }else if(tab==2){
            text(g,"阶段",10,50,MUTED);text(g,"可见",75,50,MUTED);text(g,"图标",117,50,MUTED);text(g,"名字色号",w-117,50,MUTED);
            for(var stage:Stage.values()){
                int i=stage.ordinal(),py=65+i*styleGap();
                var style=styles.get(i);String icon=style.icon().isEmpty()?poi.icon():style.icon();
                if(!AtlasMapSymbols.marker(g,icon,x+8,y+py,16))
                    g.blit(AtlasScreen.iconTexture(icon),x+8,y+py,16,16,0f,0f,32,32,32,32);
                if(stage==Stage.DONE){
                    text(g,"空闲",27,py+5,TEXT);
                    text(g,"原路标图标 · 继承标签颜色",117,py+5,MUTED);
                    continue;
                }
                String rgb=colors.get(i).getValue();
                text(g,stage.label,27,py+5,rgb.matches("#?[A-Fa-f0-9]{6}")?0xff000000|Integer.parseInt(rgb.replace("#",""),16):TEXT);
            }
            hint=source==Source.LEGACY?"仅条件模式沿用原样式":"前置未满足或已交付时进入空闲 · 隐藏规则优先";
        }else{
            var list=matches();limit=Math.max(0,list.size()-capacity);scroll=Math.min(limit,scroll);
            for(int i=scroll;i<list.size()&&i<scroll+capacity;i++){
                int py=y+77+(i-scroll)*19;var row=list.get(i);
                if(my>=py&&my<py+19||tab==3&&row.getKey()==id())g.fill(x+8,py,x+w-8,py+18,0xff425950);
                text(g,"#"+row.getKey(),12,py-y+5,BRASS);text(g,row.getValue(),65,py-y+5,TEXT);
            }
            hint=(tab==4?"工程条件":PlayerMarkers.questStatus)+" · "+list.size()+" 项 · 滚轮翻页";
        }
        text(g,warning.isEmpty()?hint:warning,10,h-39,warning.isEmpty()?MUTED:0xffff9579);
        super.render(g,mx,my,dt);
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(tab==5&&button==0&&cnpc()&&id()>=0&&manual()&&mx>=x+8&&mx<x+w-8&&my>=y+110&&my<y+110+capacity*19){
            int i=scroll+(int)((my-y-110)/19);
            var list=choices();
            if(i<list.size()){
                int n=list.get(i);warning="";
                if(!required.remove(n)){
                    if(required.size()>=QuestDisplay.MAX_REQUIREMENTS)warning="最多选 32 个前置";
                    else required.add(n);
                }
            }
            return true;
        }
        if((tab==3||tab==4)&&button==0&&mx>=x+8&&mx<x+w-8&&my>=y+77&&my<y+77+capacity*19){
            int n=scroll+(int)((my-y-77)/19);var rows=matches();
            if(n<rows.size()){
                if(tab==4){candidate=rows.get(n).getValue();show(1);return true;}
                String last=number;number=String.valueOf(rows.get(n).getKey());
                if(!last.equals(number)){required.clear();gate=Gate.AUTO;}
                if(prefix.isBlank()||prefix.equals("cnpc_"+last))prefix="cnpc_"+number;
                show(0);
            }
            return true;
        }
        return super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseScrolled(double mx,double my,double d){
        if(limit>0){scroll=Math.max(0,Math.min(limit,scroll+(d>0?-2:2)));if(tab==1)rebuildWidgets();}
        return true;
    }
    @Override public void tick(){if(!editor.canResume())AtlasScreen.open();else inputs.forEach(EditBox::tick);}
    @Override public void onClose(){if(editor.canResume())minecraft.setScreen(parent);else AtlasScreen.open();}
    @Override public boolean isPauseScreen(){return false;}
}
