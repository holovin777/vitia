package com.holovin.vitia;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Bounded search over already validated reversible edges. No world edits. */
final class CaveReturnPlanner {
    static final int MAX_NODES=512, MAX_STEPS=32;
    private record Node<C>(C cell,Node<C> parent,int depth){}
    private CaveReturnPlanner(){}
    static <C> List<C> find(C start,int beforeIndex,ToIntFunction<C> routeIndex,
                             Function<C,List<C>> neighbors){
        Map<C,Node<C>> seen=new HashMap<>();
        ArrayDeque<Node<C>> queue=new ArrayDeque<>();
        Node<C> root=new Node<>(start,null,0),best=null;
        seen.put(start,root);queue.add(root);
        int bestIndex=beforeIndex;
        while(!queue.isEmpty()){
            Node<C> n=queue.removeFirst();
            int index=routeIndex.applyAsInt(n.cell());
            if(n.depth()>0&&index>=0&&index<bestIndex){best=n;bestIndex=index;if(index==0)break;}
            if(n.depth()>=MAX_STEPS)continue;
            for(C q:neighbors.apply(n.cell())){
                if(seen.size()>=MAX_NODES)break;
                if(seen.containsKey(q))continue;
                Node<C> next=new Node<>(q,n,n.depth()+1);seen.put(q,next);queue.addLast(next);
            }
        }
        if(best==null)return List.of();
        ArrayList<C> out=new ArrayList<>();
        for(Node<C> n=best;n.parent()!=null;n=n.parent())out.add(n.cell());
        Collections.reverse(out);return List.copyOf(out);
    }
}
