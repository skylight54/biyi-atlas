package com.biyi.atlas.server;

import java.util.*;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/** Separate the author's graph from what this player can actually open now. */
record DialogRoutes(Set<Integer> linked, Set<Integer> offered) {
    record Node(int quest, List<Integer> children) {}
    static final DialogRoutes EMPTY=new DialogRoutes(Set.of(),Set.of());
    private static final int LIMIT=1024;

    static DialogRoutes resolve(List<Integer> roots, IntFunction<Node> lookup, IntPredicate available){
        if(roots.isEmpty())return EMPTY;
        var linked=walk(roots,lookup,id->true);
        // EntityNPCInterface.getDialog stops at the first accessible root, even if it has no quest.
        for(int id:roots)if(lookup.apply(id)!=null&&available.test(id)){
            return new DialogRoutes(linked,walk(List.of(id),lookup,available));
        }
        return new DialogRoutes(linked,Set.of());
    }
    private static Set<Integer> walk(List<Integer> roots,IntFunction<Node> lookup,IntPredicate allowed){
        var tasks=new LinkedHashSet<Integer>();
        var seen=new HashSet<Integer>();
        var queue=new ArrayDeque<>(roots);
        while(!queue.isEmpty()&&seen.size()<LIMIT){
            int id=queue.removeFirst();
            if(!seen.add(id))continue;
            var node=lookup.apply(id);
            if(node==null||!allowed.test(id))continue;
            if(node.quest>0)tasks.add(node.quest);
            queue.addAll(node.children);
        }
        return tasks;
    }
}
