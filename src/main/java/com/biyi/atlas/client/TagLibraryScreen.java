package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.*;
import java.util.function.Consumer;
import static com.biyi.atlas.client.AtlasMapChrome.*;

/** Shared picker and project label library. Only the manager commits edits immediately. */
final class TagLibraryScreen extends Screen {
    private final Screen back;
    private final EditorAtlasScreen editor;
    private final Consumer<String> apply;
    private final Map<String,String> picked=new LinkedHashMap<>();
    private final List<String> staged=new ArrayList<>();
    private final List<MarkerTags.Rule> rules=new ArrayList<>();
    private List<MarkerTags.Rule> baseline;
    private final Map<String,Integer> counts=new HashMap<>();
    private final List<Control> rows=new ArrayList<>();
    private static final String[] SWATCHES={"EFC77B","90DFC2","89BAFF","D4A2FF","FF9189","F2ECDD"};
    private int x,y,w,h,scroll,capacity,expanded=-1,formY;
    private boolean visible,confirm,teleport;
    private String warning="";
    private EditBox name,hex;
    private Control toggle,remove,travel;
    TagLibraryScreen(Screen back,EditorAtlasScreen editor,String initial,Consumer<String> apply){
        super(Component.literal(apply==null?"标签 NPC 属性自定义":"选择标签"));
        this.back=back;this.editor=editor;this.apply=apply;
        if(initial!=null)for(var tag:MarkerTags.split(initial))picked.put(MarkerTags.key(tag),tag);
        refresh();
        if(apply!=null){
            for(String n:picked.values())if(find(n)<0)staged.add(n);
            refresh();
        }
    }
    private void refresh(){
        baseline=AtlasContent.get().markerTags();
        rules.clear();rules.addAll(baseline);
        for(String n:staged)rules.add(new MarkerTags.Rule(n,true,null));
        counts.clear();
        for(var p:AtlasContent.get().places())if(p.isNpc())
            for(String tag:MarkerTags.split(p.tags()))counts.merge(MarkerTags.key(tag),1,Integer::sum);
    }
    private int find(String value){
        for(int i=0;i<rules.size();i++)if(MarkerTags.key(rules.get(i).name()).equals(MarkerTags.key(value)))return i;
        return -1;
    }
    private Control button(int left,int top,int width,String label,Runnable action){
        return addRenderableWidget(new Control(left,top,width,17,label,action));
    }
    private EditBox input(int left,int top,int width,int max,String initial){
        var box=addRenderableWidget(new EditBox(font,left,top,width,15,Component.empty()));
        box.setMaxLength(Math.max(max,initial.length()));box.setValue(initial);
        return box;
    }
    @Override protected void init(){
        w=Math.min(410,width-16);h=Math.min(350,height-12);
        x=(width-w)/2;y=(height-h)/2;
        rows.clear();
        int bottom=y+h-26;
        int reserved=expanded<0?0:apply==null?110:45;
        capacity=Math.max(1,(h-94-reserved)/20);
        scroll=Math.max(0,Math.min(scroll,rules.size()+1-capacity));
        button(x+w-51,y+6,42,"返回",this::onClose);
        for(int i=scroll;i<=rules.size()&&i<scroll+capacity;i++){
            int idx=i,top=y+46+20*(i-scroll);
            if(i==rules.size()){
                rows.add(button(x+9,top,w-18,"＋ 添加标签",()->expand(idx)));
                continue;
            }
            var rule=rules.get(i);
            boolean checked=picked.containsKey(MarkerTags.key(rule.name()));
            String prefix=apply==null?(i==expanded?"▾ ":"▸ "):(checked?"✓ ":"＋ ");
            var row=button(x+22,top,w-145,prefix+font.plainSubstrByWidth(rule.name(),w-175),()->{
                if(apply==null)expand(idx);
                else{
                    String key=MarkerTags.key(rule.name());
                    if(picked.remove(key)==null)picked.put(key,rule.name());
                    warning="";rebuildWidgets();
                }
            });
            row.selected(apply==null?expanded==idx:checked);
            rows.add(row);
        }
        if(expanded>=0){
            int fy=formY=bottom-reserved;
            boolean add=expanded==rules.size();
            var r=add?null:rules.get(expanded);
            String text=name==null?add?"":r.name():name.getValue();
            name=input(x+39,fy+5,w-53,32,text);
            name.setHint(Component.literal("标签名称"));
            if(apply==null){
                hex=input(x+40,fy+27,66,7,hex==null?add?"":r.hex():hex.getValue());
                hex.setHint(Component.literal("默认"));
                for(int i=0;i<SWATCHES.length;i++){
                    String value=SWATCHES[i];
                    button(x+110+17*i,fy+26,16,"",()->hex.setValue(value));
                }
                button(x+214,fy+26,38,"默认",()->hex.setValue(""));
                travel=button(x+111,fy+47,w-120,"",()->{teleport=!teleport;confirm=false;});
                toggle=button(x+9,fy+47,97,"",()->{visible=!visible;confirm=false;});
                if(!add){
                    button(x+9,fy+68,86,"颜色置顶",()->commit(true));
                    remove=button(x+w-98,fy+68,89,"",this::delete).tone(Tone.DANGER);
                }
            }
            button(x+9,bottom-21,(w-21)/2,"取消",()->expand(-1));
            button(x+12+(w-21)/2,bottom-21,(w-21)/2,apply!=null?"添加并选中":"保存标签",()->commit(false)).tone(Tone.PRIMARY);
        }
        if(apply!=null&&expanded<0)button(x+w-95,bottom,86,"应用选择",()->{
            String value=String.join("、",picked.values());
            if(value.length()>512){warning="标签总长度超过 512 字";return;}
            apply.accept(value);onClose();
        }).tone(Tone.PRIMARY);
    }
    private void expand(int index){
        expanded=expanded==index?-1:index;warning="";name=hex=null;confirm=false;
        if(expanded>=0){
            teleport=expanded<rules.size()&&rules.get(expanded).teleport();scroll=expanded;visible=expanded>=rules.size()||rules.get(expanded).visible();
        }
        rebuildWidgets();
        if(expanded==rules.size())setFocused(name);
    }
    private boolean unchanged(){
        if(!editor.canResume())return false;
        if(!baseline.equals(AtlasContent.get().markerTags())){warning="标签库已更新，请重新打开";return false;}
        return true;
    }
    private void commit(boolean promote){
        if(!unchanged())return;
        String value=name.getValue().strip();int existing=find(value);
        if(value.isEmpty()||MarkerTags.split(value).size()!=1||!MarkerTags.split(value).get(0).equals(value)){
            warning="请输入单个标签名称";return;
        }
        if(existing>=0&&existing!=expanded){warning="已有同名标签";return;}
        if(apply!=null){
            staged.add(value);picked.put(MarkerTags.key(value),value);
        }else{
            String rgb=hex.getValue().strip().replaceFirst("^#","");
            if(!rgb.isEmpty()&&!rgb.matches("[0-9a-fA-F]{6}")){warning="颜色请用六位十六进制值";return;}
            var rule=new MarkerTags.Rule(value,visible,rgb.isEmpty()?null:Integer.valueOf(rgb,16),teleport);
            AtlasContent.get().editMarkerTag(expanded==rules.size()?-1:expanded,rule,promote);
            editor.refreshSelectedMarker();
        }
        refresh();if(promote)scroll=0;expand(-1);
    }
    private void delete(){
        if(!unchanged())return;
        if(!confirm){confirm=true;warning="将移除所有引用，隐藏的 NPC 可能重新显示";return;}
        AtlasContent.get().editMarkerTag(expanded,null,false);
        editor.refreshSelectedMarker();
        refresh();expand(-1);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        backdrop(g,width,height);panel(g,x,y,w,h);
        g.drawString(font,title,x+10,y+10,BRASS,false);
        String hint=apply==null?"显隐与颜色用于 NPC · 传送也适用于公共路标":"可多选 · 新标签随路标保存到整个工程";
        g.drawString(font,font.plainSubstrByWidth(hint,w-18),x+10,y+29,MUTED,false);
        for(int j=0;j<rows.size()&&j+scroll<rules.size();j++){
            var r=rules.get(j+scroll);int top=y+46+j*20;
            g.fill(x+10,top+5,x+18,top+13,r.color()==null?MUTED:0xff000000|r.color());
            g.drawString(font,(r.teleport()?"传送 ":"")+"NPC "+counts.getOrDefault(MarkerTags.key(r.name()),0),x+w-115,top+5,MUTED,false);
            g.drawString(font,r.visible()?"玩家可见":"玩家隐藏",x+w-58,top+5,r.visible()?JADE:0xffff9679,false);
        }
        if(expanded>=0){
            rule(g,x+9,x+w-9,formY);
            g.drawString(font,"名称",x+10,formY+9,MUTED,false);
            if(apply==null){
                g.drawString(font,"色号",x+10,formY+31,MUTED,false);
                String color=hex.getValue().strip().replaceFirst("^#","");
                if(w>=322&&(color.isBlank()||color.matches("[0-9a-fA-F]{6}")))
                    g.drawString(font,"名字预览",x+261,formY+31,color.isEmpty()?TEXT:0xff000000|Integer.parseInt(color,16),true);
                travel.setMessage(Component.literal("玩家传送 · "+(teleport?"开放":"关闭")));
                travel.selected(teleport);
                toggle.setMessage(Component.literal("玩家可见 · "+(visible?"是":"否")));
                if(expanded<rules.size())remove.setMessage(Component.literal(confirm?"确认删除":"删除标签"));
            }
        }
        String status=warning.isEmpty()?(apply==null?"共 "+rules.size()+" 个标签":"已选 "+picked.size()+" 个")
                +(rules.size()+1>capacity?" · 滚轮翻页":""):warning;
        g.drawString(font,font.plainSubstrByWidth(status,w-(apply==null?18:109)),x+10,y+h-21,warning.isEmpty()?MUTED:0xffff9679,false);
        super.render(g,mx,my,dt);
        if(apply==null&&expanded>=0)for(int i=0;i<SWATCHES.length;i++)
            g.fill(x+113+17*i,formY+30,x+123+17*i,formY+39,0xff000000|Integer.parseInt(SWATCHES[i],16));
    }
    @Override public boolean mouseScrolled(double mx,double my,double amount){
        if(expanded<0&&rules.size()+1>capacity){
            scroll+=amount>0?-2:2;rebuildWidgets();
        }
        return true;
    }
    @Override public void tick(){
        if(!editor.canResume()){AtlasScreen.open();return;}
        if(name!=null)name.tick();if(hex!=null)hex.tick();
    }
    @Override public void onClose(){if(editor.canResume())minecraft.setScreen(back);else AtlasScreen.open();}
    @Override public boolean isPauseScreen(){return false;}
}
