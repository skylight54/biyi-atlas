package com.biyi.atlas.client;

import com.biyi.atlas.BiyiAtlas;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 游戏内**图片选择器**：列出预设文件夹里的图片让你挑，不需要弹系统资源管理器。
 *
 * <p>预设文件夹：{@code <游戏目录>/biyi_atlas/import}（不存在会自动创建）。
 * 把 PNG/JPG 丢进去，然后在游戏里打开这个界面选即可。</p>
 */
public class AtlasImagePickerScreen extends Screen {

    private final Screen parent;
    private List<Path> files;
    private int page, rows, x, y, w;

    public AtlasImagePickerScreen(Screen parent) {
        super(Component.literal("导入地标图标"));
        this.parent = parent;
    }

    /** 预设导入文件夹（自动创建）。 */
    public static Path importFolder() {
        Path dir = FMLPaths.GAMEDIR.get().resolve(BiyiAtlas.MODID).resolve("import");
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {
            // 建不出来就只读列出，不影响使用
        }
        return dir;
    }

    /** 列出可导入的图片（按文件名排序）。 */
    public static List<Path> listImages() {
        List<Path> result = new ArrayList<>();
        Path dir = importFolder();
        if (!Files.isDirectory(dir)) {
            return result;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg");
                    })
                    .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase()))
                    .forEach(result::add);
        } catch (IOException ignored) {
            // 读不到就当空列表
        }
        return result;
    }

    @Override protected void init() {
        if(files==null)files=listImages();
        w=Math.min(330,width-16);
        rows=Math.max(1,Math.min(11,(height-102)/21));
        page=Math.max(0,Math.min(page,(files.size()-1)/rows));
        x=(width-w)/2;y=(height-rows*21-86)/2;
        int top=y+43;
        for(int i=0;i<rows && page*rows+i<files.size();i++){
            Path file=files.get(page*rows+i);
            var row=new AtlasMapChrome.Control(x+10,top+21*i,w-20,19,file.getFileName().toString(),()->{
                ExternalImageImport.reportForScreen(CustomIcons.importIcon(file));
                onClose();
            });
            row.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(file.getFileName().toString())));
            addRenderableWidget(row);
        }
        int bottom=top+rows*21+10;
        if(files.size()>rows) {
            addRenderableWidget(new AtlasMapChrome.Control(x+10,bottom,54,18,"上一页",()->move(-1))).active=page>0;
            addRenderableWidget(new AtlasMapChrome.Control(x+68,bottom,54,18,"下一页",()->move(1))).active=(page+1)*rows<files.size();
        }
        addRenderableWidget(new AtlasMapChrome.Control(x+w-139,bottom,62,18,"刷新列表",()->{
            files=listImages();rebuildWidgets();
        }));
        addRenderableWidget(new AtlasMapChrome.Control(x+w-73,bottom,63,18,"返回",this::onClose));
    }

    private void move(int amount) {
        page+=amount;
        rebuildWidgets();
    }

    @Override public boolean mouseScrolled(double mx,double my,double delta) {
        if(delta!=0 && files.size()>rows)move(delta>0?-1:1);
        return true;
    }

    @Override public void render(@NotNull GuiGraphics g,int mx,int my,float dt) {
        AtlasMapChrome.backdrop(g,width,height);
        AtlasMapChrome.panel(g,x,y,w,rows*21+86);
        g.drawString(font,title,x+10,y+10,AtlasMapChrome.BRASS,false);
        String count=files.size()>rows?"第 "+(page+1)+" / "+((files.size()+rows-1)/rows)+" 页":files.size()+" 个文件";
        g.drawString(font,count,x+w-10-font.width(count),y+10,AtlasMapChrome.MUTED,false);
        g.drawString(font,"biyi_atlas/import/   ·   PNG / JPG",x+10,y+26,AtlasMapChrome.MUTED,false);
        if(files.isEmpty())g.drawCenteredString(font,"放入图标文件后，点击刷新列表",width/2,height/2-4,AtlasMapChrome.TEXT);
        super.render(g,mx,my,dt);
    }

    @Override public void onClose() {
        minecraft.setScreen(parent);
    }
}
