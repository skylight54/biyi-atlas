package com.biyi.atlas.server;

import java.util.*;
import com.biyi.atlas.server.DialogRoutes.Node;
public final class DialogChecks {
    public static void run(){
        var graph=Map.of(1,new Node(-1,List.of(3,4)),2,new Node(20,List.of()),
                3,new Node(30,List.of(5)),4,new Node(40,List.of(5)),5,new Node(50,List.of(1)));
        var roots=List.of(99,1,2);
        var first=DialogRoutes.resolve(roots,graph::get,id->id!=3);
        assert first.linked().equals(Set.of(20,30,40,50));
        assert first.offered().equals(Set.of(40,50));
        assert DialogRoutes.resolve(roots,graph::get,id->id==2).offered().equals(Set.of(20));
        assert DialogRoutes.resolve(roots,graph::get,id->id==1).offered().isEmpty();
        assert DialogRoutes.resolve(roots,graph::get,id->false).offered().isEmpty();
    }
}
