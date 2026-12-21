package com.biyi.atlas.client;

import java.util.List;
import com.biyi.atlas.map.MarkerTags;
import com.biyi.atlas.map.NpcBinding;
import com.biyi.atlas.map.QuestDisplay;
import com.biyi.atlas.map.QuestDisplay.Stage;
import java.util.Set;

/** Standalone Java 17 checks, run with assertions enabled. */
public final class EditorChecks {
    public static void main(String[] args) {
        checkWorkbench();
        checkMarkers();
        checkNpcRules();
        checkQuestDisplay();
        checkModelWorkbench();
        checkModelFloors();
        checkRegionSelection();
        checkInkRelief();
        for (var mode : ReferencePalette.Mode.values()) {
            int rgb = 0xb06848;
            assert ReferencePalette.pixel(mode,rgb,72,0,0,false,0,false)
                    == ReferencePalette.pixel(mode,0xff000000 | rgb,72,0,0,false,0,false);
        }
        var boundary = List.of(p(0, 0), p(8, 0), p(8, 8), p(6, 8), p(6, 2),
                p(2, 2), p(2, 8), p(0, 8));
        assert !EditorBoundary.encloses(boundary, List.of(p(1, 7), p(7, 7), p(1, 1)));
        assert EditorBoundary.encloses(boundary, List.of(p(0, 0), p(8, 0), p(2, 2)));
        var recovery = new EditorDraft();
        var level = new Object();
        var connection = new Object();
        var point = p(-15, 34);
        var draft = new EditorDraft.Geometry("minecraft:overworld", -1, "REGION", "POLY",
                8, -13, 1.5, List.of(point));
        recovery.save(level, connection, draft);
        point[0] = 0;
        var restored = recovery.take(level, connection);
        assert restored.region().get(0)[0] == -15 && restored.layer() == -1;
        assert restored.scale() == 1.5 && restored.tool().equals("REGION");
        assert recovery.take(level, connection) == null;
        recovery.save(level, connection, draft);
        assert recovery.take(level, new Object()) == null;
        recovery.save(level, connection, draft);
        assert recovery.take(new Object(), connection) == null;
        System.out.println("EditorChecks PASS");
    }

    private static void checkQuestDisplay(){
        var q=new QuestDisplay(QuestDisplay.Source.DUAL,49,"adam",QuestDisplay.DEFAULTS);
        for(var stage:Stage.values()){
            var tags=QuestDisplay.snapshot("adam",stage);
            assert q.resolve(tags,false,id->{throw new AssertionError();})==stage;
            assert q.resolve(tags,true,id->null)==null;
            assert q.resolve(Set.of("adam_start"),true,id->id==49?stage:null)==stage;
        }
        assert q.fromTags(Set.of("adam_start","adam_ready","adam_done"))==Stage.DONE;
        assert !new QuestDisplay(QuestDisplay.Source.CNPC,-1,"",QuestDisplay.DEFAULTS).valid();
        assert new QuestDisplay(QuestDisplay.Source.CNPC,2,"",QuestDisplay.DEFAULTS).resolve(Set.of(),false,id->Stage.DONE)==null;
        assert !new NpcBinding(NpcBinding.Mode.STORY,"a,!a",null,q).valid();
        assert !QuestDisplay.validPrefix("adam quest");
        var b=new NpcBinding(NpcBinding.Mode.STORY,"",null,q);
        assert b.valid()&&b.conditionTest().test(Set.of());
        var json=new com.google.gson.JsonObject();json.add("npcBinding",b.json());
        assert NpcBinding.read(json).equals(b);
        assert q.allowsOffer(List.of(),n->false);
        assert !q.allowsOffer(List.of(3),n->false);
        assert q.allowsOffer(List.of(3,5),n->n==5);
        for(var gate:List.of(QuestDisplay.Gate.ALL,QuestDisplay.Gate.ANY)){
            var locked=new QuestDisplay(q.source(),q.id(),q.prefix(),q.styles(),gate,List.of(1,3));
            assert locked.valid();
            assert !locked.allowsOffer(List.of(),n->false);
            assert locked.allowsOffer(List.of(),n->true);
            assert locked.allowsOffer(List.of(),n->n==3)==(gate==QuestDisplay.Gate.ANY);
            var gated=new NpcBinding(NpcBinding.Mode.STORY,"",java.util.UUID.randomUUID(),locked);
            json.add("npcBinding",gated.json());
            assert NpcBinding.read(json).equals(gated);
        }
        assert !new QuestDisplay(q.source(),q.id(),q.prefix(),q.styles(),QuestDisplay.Gate.ALL,List.of(49)).valid();
        assert !new QuestDisplay(q.source(),q.id(),q.prefix(),q.styles(),QuestDisplay.Gate.ANY,List.of()).valid();
        json.add("npcBinding",b.json());
        var old=new NpcBinding(NpcBinding.Mode.STORY,"adam_start,!adam_done",null);
        json.add("npcBinding",old.json());
        assert !old.json().has("quest")&&NpcBinding.read(json).equals(old);
        var npc=new com.biyi.atlas.map.AtlasPlace("商人","npc",net.minecraft.resources.ResourceLocation.tryParse("minecraft:overworld"),
                0,"village",12,34,"shop",0x334455,"杂货铺",true,true,"npc1","商店",72,b);
        var idle=q.markerState(Stage.AVAILABLE,false);
        assert idle==QuestDisplay.MarkerState.IDLE&&idle.objective==null;
        assert q.markerState(Stage.DONE,true)==idle;
        assert q.renderMarker(npc,idle)==npc;
        assert q.render(npc,Stage.DONE).icon().equals("shop");
        assert q.markerState(Stage.AVAILABLE,true).objective==Stage.AVAILABLE;
        assert q.markerState(Stage.READY,false).objective==Stage.READY;
        assert q.markerState(Stage.ACTIVE,false).objective==Stage.ACTIVE;
        assert q.markerState(null,false)==QuestDisplay.MarkerState.HIDDEN;
        var styles=new java.util.ArrayList<>(q.styles());
        styles.set(3,new QuestDisplay.Style(true,"quest_done",0xb6c0c5));
        var migrated=new QuestDisplay(q.source(),49,"adam",styles);
        assert migrated.style(Stage.DONE).color()==null&&migrated.render(npc,Stage.DONE)==npc;
        styles.set(3,new QuestDisplay.Style(false,"",null));
        var hidden=new QuestDisplay(q.source(),49,"adam",styles);
        assert hidden.render(npc,Stage.DONE)==null;
        assert hidden.markerState(Stage.AVAILABLE,false)==QuestDisplay.MarkerState.HIDDEN;
        assert hidden.markerState(Stage.AVAILABLE,true).objective==Stage.AVAILABLE;
    }

    private static void checkNpcRules(){
        var one=new MarkerTags.Rule("向导",true,0x99ddbb);
        var two=new MarkerTags.Rule("商人",true,0xefaa77);
        var hide=new MarkerTags.Rule("音乐",false,null);
        var rules=List.of(one,two,hide);
        assert MarkerTags.split(" NPC，音乐、npc;  商人  ").equals(List.of("NPC","音乐","商人"));
        assert MarkerTags.replace("NPC、音乐","npc","商人").equals("商人、音乐");
        assert MarkerTags.replace("NPC、音乐","音乐","").equals("NPC");
        assert MarkerTags.resolve(rules,"商人、向导").color().equals(one.color());
        assert !MarkerTags.resolve(rules,"商人、向导、音乐").visible();
        assert MarkerTags.resolve(rules,"").visible();
        var root=new com.google.gson.JsonObject();
        root.add("MarkerTags",MarkerTags.json(rules));
        assert MarkerTags.read(root).equals(rules);
        assert !MarkerTags.permitsTeleport(MarkerTags.read(root),"商人、向导");
        var travel=new MarkerTags.Rule("Transit",true,null,true);
        root.add("MarkerTags",MarkerTags.json(List.of(one,travel,hide)));
        assert MarkerTags.permitsTeleport(MarkerTags.read(root),"向导、transit");
        assert !MarkerTags.permitsTeleport(MarkerTags.read(root),"向导");
        assert !MarkerTags.resolve(MarkerTags.read(root),"音乐、Transit").visible();
        var binding=new NpcBinding(NpcBinding.Mode.STORY,"start,!done,chapter.one",java.util.UUID.randomUUID());
        var allowed=binding.conditionTest();
        assert allowed.test(java.util.Set.of("chapter.one","start"));
        assert !allowed.test(java.util.Set.of("chapter.one","start","done"));
        assert !allowed.test(java.util.Set.of("start"));
        assert !new NpcBinding(NpcBinding.Mode.STORY,"",null).valid();
        assert !new NpcBinding(NpcBinding.Mode.STORY,"a,,b",null).valid();
        assert !new NpcBinding(NpcBinding.Mode.FOLLOW,"",null).valid();
        root.add("npcBinding",binding.json());
        assert NpcBinding.read(root).equals(binding);
        root.addProperty("type","npc");
        var npc=com.biyi.atlas.map.AtlasPlace.fromJson(root);
        var saved=npc.withBasic("导游","向前走").withRegion("chapter").withInteractive(false).identified("guide","向导",72);
        assert com.biyi.atlas.map.AtlasPlace.fromJson(saved.toJson()).binding().equals(binding);
    }

    private static void checkMarkers(){
        var dim=net.minecraft.resources.ResourceLocation.tryParse("minecraft:overworld");
        var old=com.biyi.atlas.map.AtlasPlace.poi("驿站",dim,0,"root",-0.05,6.5,"town",0x26564c,"补给");
        assert old.key().equals("minecraft:overworld|0|驿站");
        assert !old.toJson().has("markerId") && old.coordinates().equals("X -1  Z 6");
        var first=old.identified("one","商人、补给",79);
        var second=old.identified("two","",null);
        assert !first.key().equals(second.key());
        var edited=first.withBasic("商人","在树屋").withRegion("child").withInteractive(false);
        assert edited.key().equals(first.key()) && edited.tags().equals(first.tags());
        assert edited.coordinates().equals("X -1  Y 79  Z 6");
        for(var p:List.of(old,first,second,edited))
            assert p.equals(com.biyi.atlas.map.AtlasPlace.fromJson(p.toJson()));
        var pin=com.biyi.atlas.map.AtlasWaypoint.of("个人",0,6);
        var hits=new MarkerHits(40,44);
        hits.add(first,null,false,40,51,14);
        hits.add(second,null,false,40,51,14);
        hits.add(null,pin,true,40,51,14);
        hits.add(old,null,false,40,42,14);
        assert hits.size()==3;
        assert hits.choose(null,null,false).own();
        assert hits.choose(null,pin,true).place()==second;
        assert hits.choose(second,null,false).place()==first;
        assert hits.choose(first,null,false).own();
    }

    private static void checkModelWorkbench() {
        for (int width : new int[]{240, 280, 320, 356, 357, 427, 640}) {
            var layout = ModelWorkbenchLayout.forWidth(width);
            var items = ModelWorkbenchLayout.Item.values();
            for (int i = 0; i < items.length; i++) {
                var rect = layout.at(items[i]);
                assert rect.x() >= 4 && rect.x() + rect.width() <= width - 4;
                assert rect.y() >= 4 && rect.y() + rect.height() < layout.height();
                for (int j = i + 1; j < items.length; j++) {
                    var other = layout.at(items[j]);
                    assert rect.y() + rect.height() <= other.y() || other.y() + other.height() <= rect.y()
                            || rect.x() + rect.width() <= other.x() || other.x() + other.width() <= rect.x();
                }
            }
            assert layout.at(ModelWorkbenchLayout.Item.MAX_Y_LABEL).y() == layout.at(ModelWorkbenchLayout.Item.MAX_Y).y();
            assert layout.at(ModelWorkbenchLayout.Item.BOX).y() > layout.at(ModelWorkbenchLayout.Item.PUBLISH).y();
        }
    }

    private static void checkWorkbench() {
        for (int width : new int[]{320, 427, 640, 960}) {
            int height = width * 9 / 16;
            var frame = EditorWorkbench.frame(width, height);
            assert frame.drawer().x() + frame.drawer().width() == width - 5;
            assert frame.contentBottom() - frame.contentTop() >= 20;
            for (boolean drawing : new boolean[]{false, true}) {
                var controls = EditorWorkbench.controls(width, height, drawing);
                assert controls.stream().filter(c->c.y()==29).map(EditorWorkbench.Control::action).toList()
                        .equals(List.of(EditorWorkbench.Action.TREE,EditorWorkbench.Action.TOOLS,
                                EditorWorkbench.Action.MARKERS,EditorWorkbench.Action.STYLE,EditorWorkbench.Action.DRAW,EditorWorkbench.Action.PUBLISH));
                assert controls.stream().anyMatch(c -> c.action() == EditorWorkbench.Action.FINISH) == drawing;
                for (int i = 0; i < controls.size(); i++) {
                    var c = controls.get(i);
                    assert c.x() >= 0 && c.x() + c.width() <= width && c.y() + 18 <= height;
                    for (var other : controls.subList(i + 1, controls.size())) {
                        assert c.y() + 18 <= other.y() || other.y() + 18 <= c.y()
                                || c.x() + c.width() <= other.x() || other.x() + other.width() <= c.x();
                    }
                }
            }
        }
        var bench = new EditorWorkbench();
        assert bench.sourceStatus(0,true).equals("实景参考 · 日景");
        assert bench.sourceStatus(1,true).contains("楼层 1");
    }

    private static void checkRegionSelection(){
        var parent=region("{'id':'root','outline':[[0,0],[32,0],[32,32],[0,32]]}");
        var child=region("{'id':'child','parent':'root','mapArea':false,'outline':[[2,2],[20,2],[20,20],[2,20]]}");
        var inner=region("{'id':'inner','parent':'child','mapArea':false,'outline':[[3,3],[10,3],[10,10],[3,10]]}");
        assert PlayerAtlasScreen.deepestRegion(List.of(parent, child, inner), 5, 5)==inner;
        assert PlayerAtlasScreen.deepestRegion(List.of(inner, child, parent), 15, 15)==child;
        assert PlayerAtlasScreen.deepestRegion(List.of(child, parent), 30, 30)==parent;
        assert PlayerAtlasScreen.deepestRegion(List.of(child, parent), 40, 40)==null;
    }

    private static com.biyi.atlas.map.AtlasRegion region(String json){
        return com.biyi.atlas.map.AtlasRegion.fromJson(com.google.gson.JsonParser.parseString(json).getAsJsonObject());
    }

    private static void checkModelFloors(){
        long mib=1L<<20;
        assert RegionModelScreen.retainFloor(240_000,48*mib);
        assert !RegionModelScreen.retainFloor(240_001,48*mib);
        assert !RegionModelScreen.retainFloor(1,48*mib+1);
        assert RegionModelScreen.retainView(954_754,228_932_640L+29_477_808);
        assert !RegionModelScreen.retainView(1_100_001,1);
        assert !RegionModelScreen.retainView(1,256*mib+1);
        assert RegionModelMesh.budgetNanos(20)==8_000_000;
        assert RegionModelMesh.budgetNanos(120)==4_000_000;
        var site=region("{'id':'site','outline':[[-8,-8],[8,-8],[8,8],[-8,8]]}");
        var floor=new RegionModelFloor(site,new com.biyi.atlas.map.AtlasRegion.LocalFloor(1,"树屋",114,138));
        var blocks=RegionModelScreen.viewerBlocks(5);
        var lower=new net.minecraft.core.BlockPos(-2,114,-3);
        var upper=new net.minecraft.core.BlockPos(4,138,5);
        // Isolated positions only. Each face test immediately finds an empty neighbour.
        for(var point:List.of(lower,upper,lower.below(),upper.above(),upper.east(5)))blocks.put(point,null);
        var probe=new net.minecraft.core.BlockPos.MutableBlockPos();
        assert blocks.containsKey(probe.set(lower))&&blocks.containsKey(probe.set(upper));
        assert !blocks.containsKey(probe.set(upper.below()));
        assert List.copyOf(blocks.keySet()).equals(List.of(lower,upper,lower.below(),upper.above(),upper.east(5)));
        var volume=new RegionModelFloor.Volume(floor,blocks,lower);
        volume.prepare(blocks).join();
        assert volume.faces.equals(List.of(lower,upper))&&volume.size()==2;
        assert volume.contains(lower)&&!volume.contains(upper.above());
        assert volume.advance(blocks)&&volume.faces.size()==2;
        var stale=new RegionModelFloor.Volume(floor,blocks,lower);
        stale.cancel();
        stale.prepare(blocks).join();
        assert stale.faces.isEmpty()&&stale.size()==0;
    }

    private static void checkGroundSeams(com.biyi.atlas.map.AtlasRegion area){
        var survey=new com.biyi.atlas.map.TerrainSurvey();
        survey.put(0,0,62,0);
        int[] floor=new int[16],scene=new int[16];
        for(int i=0;i<16;i++){
            floor[i]=com.biyi.atlas.map.ReliefGround.pack(i<8?70:62,com.biyi.atlas.map.ReliefGround.WATER);
            scene[i]=com.biyi.atlas.map.ReliefScene.pack(0xf0,0xf0,0,1,0);
        }
        // One continuous column, one missing floor, and a detached stone roof.
        floor[6]=floor[7]=com.biyi.atlas.map.ReliefGround.NONE;
        survey.putGround(0,0,floor);
        survey.putScene(0,0,scene);
        int roof=7|(90<<4)|(net.minecraft.world.level.material.MapColor.STONE.id<<26);
        survey.putRelief(0,0,new com.biyi.atlas.map.ReliefBlocks.Cell(new int[]{roof},null));
        var window=new InkReliefRaster.Window(new InkReliefRaster.ViewBox(-4,-48,8,24),63,4);
        var surface=InkReliefRaster.bake(area,survey,List.of(),-64,320,4096,window,()->false).surface();
        var hit=surface.worldAt(surface.textureX(1.5),surface.textureY(2,66));
        assert hit!=null&&hit[1]>=1&&hit[1]<2;
        assert surface.worldAt(surface.textureX(2.5),surface.textureY(2,66))==null;
        assert surface.worldAt(surface.textureX(3.5),surface.textureY(2,80))==null;
        assert surface.worldAt(surface.textureX(3.5),surface.textureY(1.5,91))!=null;
    }

    private static void checkInkRelief(){
        var root=region("{'id':'ink','outline':[[-16,-16],[16,-16],[16,16],[-16,16]]}");
        var hidden=region("{'id':'concealed','parent':'ink','mapArea':false,'outline':[[1,-9],[9,-9],[9,5],[1,5]]}");
        short[] row={90,Short.MIN_VALUE,64,64,68};
        assert InkReliefRaster.horizon(row,2,-1,2,64)==0;
        assert InkReliefRaster.horizon(row,2,1,2,64)==169;
        assert InkReliefRaster.horizon(row,2,1,1,64)==0;
        var terrain=new com.biyi.atlas.map.TerrainSurvey();
        for(int z=-4;z<4;z++)for(int x=-4;x<4;x++)terrain.put(x,z,64+x+z,x<0?0:1);
        var surface=InkReliefRaster.bake(root,terrain,List.of(hidden),-64,320,4096,()->false).surface();
        var quick=InkReliefRaster.previewPixels(surface,null,-64,320,()->false);
        assert java.util.Arrays.stream(quick.pixels()).anyMatch(pixel->pixel!=0);
        assert InkReliefRaster.previewPixels(surface,null,-64,320,()->true)==null;
        // A tall building in an undiscovered area must not change even the temporary silhouette.
        terrain.put(1,0,270,com.biyi.atlas.map.TerrainSurvey.BUILDING);
        var masked=InkReliefRaster.bake(root,terrain,List.of(hidden),-64,320,4096,()->false).surface();
        assert java.util.Arrays.equals(quick.pixels(),InkReliefRaster.previewPixels(masked,null,-64,320,()->false).pixels());
        terrain.put(1,0,65,1);
        var grove=region("{'id':'grove','outline':[[0,0],[4,0],[4,4],[0,4]]}");
        checkGroundSeams(grove);
        var tree=new com.biyi.atlas.map.TerrainSurvey();
        tree.put(0,0,64,0);
        int[] floorSamples=new int[16],canopy=new int[16];
        java.util.Arrays.fill(floorSamples,com.biyi.atlas.map.ReliefGround.pack(64,0));
        canopy[5]=com.biyi.atlas.map.ReliefScene.pack(0xf0,0xf0,40,4,0);
        tree.putGround(0,0,floorSamples);
        tree.putScene(0,0,canopy);
        var treeSurface=InkReliefRaster.bake(grove,tree,List.of(),-64,320,4096,()->false).surface();
        var crown=InkReliefRaster.previewPixels(treeSurface,new int[][]{canopy},-64,320,()->false);
        int mid=crown.height()/2*crown.width();
        assert crown.pixels()[0]!=0&&crown.pixels()[mid]==0;
        canopy[5]=com.biyi.atlas.map.ReliefScene.withTrunk(canopy[5]);
        assert InkReliefRaster.previewPixels(treeSurface,new int[][]{canopy},-64,320,()->false).pixels()[mid]!=0;
        var inlet=region("{'id':'inlet','outline':[[-14,-14],[14,-14],[14,14],[6,14],[2,-6],[-6,14],[-14,14]]}");
        var coast=InkReliefRaster.bake(inlet,terrain,List.of(),-64,320,4096,()->false).surface();
        for(int cz=-14;cz<=14;cz+=4)for(int cx=-14;cx<=14;cx+=4)
            assert (coast.altitude(cx,cz,-999)!=-999)==inlet.contains(cx,cz);
        double x=-10.5,z=6,y=surface.altitude(x,z,0);
        assert y>50;
        var picked=surface.worldAt(surface.textureX(x),surface.textureY(z,y));
        for(double altitude:new double[]{-21.25,0,68.5,311})
            assert Math.abs(surface.projectedAltitude(z,surface.textureY(z,altitude))-altitude)<1e-8;
        assert picked!=null&&Math.abs(picked[0]-x)<.01&&Math.abs(picked[1]-z)<.01;
        double seam=7.5;
        var nearSeam=surface.worldAt(surface.textureX(x),surface.textureY(seam,surface.altitude(x,seam,0)));
        // On a rasterized seam the visible pixel can belong to the adjacent cell.
        assert nearSeam!=null&&Math.abs(nearSeam[1]-seam)<surface.step();
        assert surface.altitude(5,0,-999)==-999;
        for(int sy=0;sy<surface.height();sy++)for(int sx=0;sx<surface.width();sx++){
            var owner=surface.worldAt(sx+.5,sy+.5);
            assert owner==null||!hidden.contains(owner[0],owner[1]);
        }
        var camera=new com.biyi.atlas.map.MapViewport(48,40,-8,10,4);
        var view=InkReliefRaster.ViewBox.visible(camera);
        assert view.buffered().contains(view);
        assert view.buffered().intersects(view.expand(50,50));
        assert !view.intersects(new InkReliefRaster.ViewBox(view.east(),0,100,100));
        var hudCamera=new com.biyi.atlas.map.MapViewport(176,176,-1311.5,-989.5,.65);
        var hudView=InkReliefMap.hudView(hudCamera,122,63);
        double projectedZ=hudCamera.centerZ()+(63-122)*InkReliefRaster.ELEVATION/InkReliefRaster.DEPTH;
        assert Math.abs((hudView.north()+hudView.south())*.5-projectedZ)<1e-8;
        assert InkReliefMap.hudDensity(hudView,1.95,4096)==2;
        assert InkReliefMap.hudDensity(hudView,1.95,512)==0;
        assert InkReliefMap.hudDensity(view,5,4096)==8;
        assert InkReliefMap.keepPrevious(2308,1156,2308,1284);
        assert InkReliefMap.keepPrevious(2000,1500,2000,1500);
        assert !InkReliefMap.keepPrevious(2000,1501,2000,1500);
        assert !InkReliefMap.keepPrevious(4096,1200,4096,1200);
        // A cropped image has its own pixel origin but must keep terrain and hit coordinates aligned.
        var window=new InkReliefRaster.Window(view.buffered(),64,4);
        var zoomed=InkReliefRaster.bake(root,terrain,List.of(hidden),-64,320,4096,window,()->false).surface();
        assert zoomed.density()==4 && zoomed.altitude(x,z,0)==y;
        var highResolutionPick=zoomed.worldAt(zoomed.textureX(x),zoomed.textureY(z,y));
        assert highResolutionPick!=null&&Math.abs(highResolutionPick[0]-x)<.01&&Math.abs(highResolutionPick[1]-z)<.01;
        for(int sy=0;sy<zoomed.height();sy++)for(int sx=0;sx<zoomed.width();sx++){
            var owner=zoomed.worldAt(sx+.5,sy+.5);
            assert owner==null||!hidden.contains(owner[0],owner[1]);
        }
        var ground=new int[16];
        java.util.Arrays.fill(ground,com.biyi.atlas.map.ReliefGround.pack(62,0));
        for(int i=1;i<=6;i++)ground[i]=com.biyi.atlas.map.ReliefGround.pack(62,i+8);
        for(int depth=2;depth<=15;depth++){
            int shallow=InkReliefRaster.waterColor(depth-1),deep=InkReliefRaster.waterColor(depth);
            assert (shallow>>>16)>(deep>>>16)&&(shallow>>8&255)>(deep>>8&255);
        }
        assert InkReliefRaster.waterColor(16)==InkReliefRaster.waterColor(15);
        assert InkReliefRaster.waterColor(0)==0x487e98;
        ground[9]=com.biyi.atlas.map.ReliefGround.pack(83,3);
        ground[10]=com.biyi.atlas.map.ReliefGround.pack(58,5);
        ground[11]=com.biyi.atlas.map.ReliefGround.NONE;
        terrain.putGround(-3,1,ground);
        int[] scene=new int[16];
        scene[0]=com.biyi.atlas.map.ReliefScene.pack(0x37,0xf2,15,3,2);
        scene[0]=com.biyi.atlas.map.ReliefScene.withTrunk(scene[0]);
        scene[9]=com.biyi.atlas.map.ReliefScene.pack(0xff,0xff,0,0,0);
        scene[11]=com.biyi.atlas.map.ReliefScene.UNKNOWN;
        terrain.putScene(-3,1,scene);
        terrain.setPrecipitation(-3,1,com.biyi.atlas.map.TerrainSurvey.SNOWFALL);
        var merged=new com.biyi.atlas.map.TerrainSurvey();
        merged.mergeFrom(terrain);
        assert com.biyi.atlas.map.TerrainSurvey.precipitation(merged.get(-3,1))==2;
        for(int sky=0;sky<16;sky++)for(int material=0;material<4;material++){
            int raw=InkReliefRaster.faceLight((sky<<4)|7,merged.get(-3,1),material);
            int rgba=InkReliefRaster.lightChannels(raw|0x714200);
            assert (rgba&255)==(sky<<4|8|material);
            assert (rgba>>>8&255)==(material==InkReliefRaster.LAVA?255:119);
            assert (rgba>>>16)==0x7142;
        }
        terrain.putScene(1,0,new int[16]);
        var restored=new com.biyi.atlas.map.TerrainSurvey();
        restored.load(terrain.save());
        assert com.biyi.atlas.map.TerrainSurvey.precipitation(restored.get(-3,1))==2;
        assert java.util.Arrays.equals(ground,restored.groundAt(-3,1));
        assert java.util.Arrays.equals(scene,restored.sceneAt(-3,1));
        assert restored.sceneAt(1,0)!=null&&restored.sceneAt(0,0)==null;
        assert restored.filtered((px,pz)->px>=0).sceneAt(-3,1)==null;
        var day=InkReliefRaster.bake(root,restored,List.of(hidden),-64,320,4096,()->false);
        var split=InkReliefRaster.bake(root,restored,List.of(hidden),-64,320,4096,null,java.util.Map.of(),()->false,0);
        assert java.util.Arrays.equals(split.pixels(),day.pixels());
        assert java.util.Arrays.equals(split.lights(),day.lights());
        assert java.util.Arrays.equals(split.surface().owners(),day.surface().owners());
        assert day.surface().altitude(-10.5,6.5,0)==84;
        assert day.lights()!=null;
        int snow=0xffeeeeee;
        assert (InkReliefRaster.nightPixel(snow,0xff)&255)>(InkReliefRaster.nightPixel(snow,0xf0)&255)*3;
        assert InkReliefRaster.nightPixel(0,0xff)==0;
        assert com.biyi.atlas.map.ReliefScene.trunk(restored.sceneAt(-3,1)[0]);
        assert !com.biyi.atlas.map.ReliefScene.trunk(scene[11]);
        assert com.biyi.atlas.map.ReliefScene.foliage(scene[0])==2;
        assert com.biyi.atlas.map.ReliefScene.topLight(scene[0])==0xf2;
        assert com.biyi.atlas.map.ReliefScene.groundLight(scene[0])==0x37;
        var corrupt=terrain.save();
        byte[] valid=corrupt.getByteArray("sceneRelief");
        corrupt.putByteArray("sceneRelief",java.util.Arrays.copyOf(valid,valid.length-1));
        var fallback=new com.biyi.atlas.map.TerrainSurvey();
        fallback.load(corrupt);
        assert !fallback.hasScene()&&fallback.groundAt(-3,1)!=null;
        assert restored.filtered((px,pz)->px>=0).groundAt(-3,1)==null;
        var precise=InkReliefRaster.bake(root,restored,List.of(hidden),-64,320,4096,window,()->false).surface();
        assert precise.altitude(-10.5,6.5,0)==84;
        assert precise.altitude(-9.5,6.5,0)==59;
        assert precise.altitude(-8.5,6.5,-1000)==-1000;
        var precisePick=precise.worldAt(precise.textureX(-10.5),precise.textureY(6.5,84));
        assert precisePick!=null&&Math.abs(precisePick[0]+10.5)<.01&&Math.abs(precisePick[1]-6.5)<.01;
        assert InkReliefRaster.bake(root,terrain,List.of(),-64,320,4096,()->true)==null;
    }

    private static double[] p(double x, double z) { return new double[]{x, z}; }
}
