package com.biyi.atlas.client;

import com.biyi.atlas.map.AtlasContent;
import com.biyi.atlas.map.AtlasRegion;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Consumer;

/** Edit floor definitions on one child region without moving the world camera. */
final class RegionFloorsScreen extends Screen {
    private final Screen parent;
    private final String owner;
    private final Consumer<AtlasRegion> save;
    private EditBox number, name, low, high;
    private String feedback = "";
    private int left, top;

    RegionFloorsScreen(Screen parent, String owner, Consumer<AtlasRegion> save) {
        super(Component.literal("局部楼层"));
        this.parent = parent;
        this.owner = owner;
        this.save = save;
    }
    private AtlasRegion region() { return AtlasContent.get().regionById(owner); }
    @Override protected void init() {
        left = (width-260)/2;
        top = (height-160)/2;
        number = input(0,43,52,"层号");
        name = input(58,43,202,"名称");
        low = input(0,83,85,"最低 Y");
        high = input(94,83,85,"最高 Y");
        button(184,83,76,"浏览已有层",this::next);
        button(0,119,92,"保存本层",this::storeFloor);
        button(98,119,75,"移除本层",this::removeFloor);
        button(179,119,81,"返回",this::onClose);
        var r = region();
        if (r != null && !r.localFloors().isEmpty()) showFloor(r.localFloors().get(0));
    }
    private EditBox input(int x,int y,int w,String label) {
        var box = new EditBox(font,left+x,top+y,w,18,Component.literal(label));
        return addRenderableWidget(box);
    }
    private void button(int x,int y,int w,String text,Runnable action) {
        addRenderableWidget(new AtlasMapChrome.Control(left+x,top+y,w,18,text,action)
                .tone(text.startsWith("保存")?AtlasMapChrome.Tone.PRIMARY:text.startsWith("移除")?AtlasMapChrome.Tone.DANGER:AtlasMapChrome.Tone.NORMAL));
    }
    private void showFloor(AtlasRegion.LocalFloor floor) {
        number.setValue(String.valueOf(floor.number())); name.setValue(floor.name());
        low.setValue(String.valueOf(floor.minY())); high.setValue(String.valueOf(floor.maxY()));
    }
    private void next() {
        var r = region();
        if (r == null || r.localFloors().isEmpty()) { feedback="尚无局部楼层，可填写后保存"; return; }
        var floors = r.localFloors();
        int i=0;
        while (i<floors.size() && !number.getValue().equals(String.valueOf(floors.get(i).number()))) i++;
        showFloor(floors.get(i==floors.size()?0:(i+1)%floors.size()));
    }
    private void storeFloor() {
        var r = region();
        if (!AtlasAuthoring.confirmed() || r==null || !r.isChild()) return;
        try {
            var floor = new AtlasRegion.LocalFloor(Integer.parseInt(number.getValue().trim()),name.getValue().trim(),
                    Integer.parseInt(low.getValue().trim()),Integer.parseInt(high.getValue().trim()));
            var list = new ArrayList<>(r.localFloors());
            list.removeIf(f->f.number()==floor.number());
            list.add(floor);
            list.sort(Comparator.comparingInt(AtlasRegion.LocalFloor::number));
            save.accept(r.withLocalFloors(list));
            feedback="已保存 · "+floor.name();
        } catch (IllegalArgumentException e) { feedback="请填写非零层号、名称和有效的整数 Y 范围"; }
    }
    private void removeFloor() {
        var r=region();
        if (r==null || !AtlasAuthoring.confirmed()) return;
        var floor=r.localFloors().stream().filter(f->String.valueOf(f.number()).equals(number.getValue().trim())).findFirst();
        if (floor.isEmpty()) { feedback="请选择已保存的楼层"; return; }
        minecraft.setScreen(new ConfirmScreen(yes->{
            var current=region();
            if (yes && AtlasAuthoring.confirmed() && current!=null && current.localFloors().contains(floor.get()))
                save.accept(current.withLocalFloors(current.localFloors().stream().filter(f->!f.equals(floor.get())).toList()));
            minecraft.setScreen(this);
        },Component.literal("移除「"+floor.get().name()+"」？"),Component.literal("仅移除此子区域的楼层定义")));
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        AtlasMapChrome.backdrop(g,width,height);
        AtlasUiTheme.panel(g,left-8,top-6,276,166);
        var r=region();
        g.drawString(font,"局部楼层 · "+(r==null?"":font.plainSubstrByWidth(AtlasScreen.shortRegionLabel(r),190)),left,top,AtlasMapChrome.TEXT,false);
        g.drawString(font,"地表为 0 层，地下用负数，地上用正数",left,top+15,AtlasMapChrome.MUTED,false);
        g.drawString(font,"层号",left,top+31,AtlasMapChrome.TEXT,false);
        g.drawString(font,"名称",left+58,top+31,AtlasMapChrome.TEXT,false);
        g.drawString(font,"最低 Y",left,top+71,AtlasMapChrome.TEXT,false);
        g.drawString(font,"最高 Y",left+94,top+71,AtlasMapChrome.TEXT,false);
        g.drawString(font,feedback,left,top+145,AtlasMapChrome.TEXT,false);
        super.render(g,mx,my,dt);
    }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
