package com.biyi.atlas.client;

import com.biyi.atlas.map.*;
import java.util.*;

public final class ReleaseChecks {
    public static void main(String[] args){
        com.biyi.atlas.server.DialogChecks.run();
        String data="""
                [{"tag_name":"v0.2.0-preview.10","draft":false,"prerelease":true},
                 {"tag_name":"v0.1.1","draft":false,"prerelease":false},
                 {"tag_name":"v0.3.0","draft":true,"prerelease":false},
                 {"tag_name":"other","draft":false,"prerelease":false}]
                """;
        assert AtlasUpdates.latest(data,"0.1.0").equals("发现新版 v0.1.1");
        assert AtlasUpdates.latest(data,"0.2.0-preview.2").endsWith("preview.10");
        assert AtlasUpdates.latest(data,"0.2.0").equals("暂无更新");
        assert AtlasUpdates.Version.parse("0.2.0").compareTo(AtlasUpdates.Version.parse("0.2.0-preview.10"))>0;
        var icon=Base64.getEncoder().encodeToString(new byte[RegionPass.BYTES]);
        var pass=new RegionPass("云关令",icon,false);
        assert new RegionPass("","bad",true).equals(RegionPass.DEFAULT);
        var region=new AtlasRegion("area/1","云关",net.minecraft.resources.ResourceLocation.tryParse("minecraft:overworld"),0,
                List.of(new double[]{0,0},new double[]{10,0},new double[]{10,10}),0,0,40,"云关",1,1,true,
                "license","area/1",false,"",List.of(),"area",false,true);
        assert AtlasRegion.fromJson(region.toJson()).pass().showLockedName();
        var saved=region.withPass(pass).withFlags(false,false).withLayer(1).withOutline(region.outline(),1,1);
        assert AtlasRegion.fromJson(saved.toJson()).pass().equals(pass);
        assert pass.title("云关").equals("云关令");
        System.out.println("PASS automatic quest routes, update channels, region pass and locked name persistence");
    }
}
