package com.holovin.vitia;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Function;
import java.util.function.Predicate;

/** Bounded, reversible approaches to one confirmed ore. Steps pin the exact permitted edit. */
final class VeinRoute {
    static final int MAX_STEPS=MineProspecting.MAX_STEPS+2, MAX_SUPPORTS=3;
    static final int MAX_PROBES=MineProspecting.MAX_LANE_CHECKS*MineProspecting.MAX_STEPS;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int[] HEIGHTS={0,-1,1};

    enum Tile {
        OPEN, ROCK, GAP, UNLOADED, HAZARD, PROTECTED, FLOOR, ROOF, UNSAFE_CUT, DEFERRED, LIMIT;
        MineProspecting.Column column(){
            return switch(this){
                case OPEN -> MineProspecting.Column.OPEN;
                case ROCK -> MineProspecting.Column.ROCK;
                default -> MineProspecting.Column.BLOCKED;
            };
        }
    }
    record Point(int x,int y,int z) {
        Point(int x,int z){this(x,0,z);}
    }
    enum Action { WALK, DIG, BUILD, PLACED }
    record Step(int dx,int dy,int dz,Action action) {
        Step {
            if(Math.abs((long)dx)+Math.abs((long)dz)!=1||dy< -1||dy>1||action==null)
                throw new IllegalArgumentException("invalid vein step");
        }
        Step(int dx,int dz,boolean dig){this(dx,0,dz,dig?Action.DIG:Action.WALK);}
        boolean dig(){return action==Action.DIG;}
        boolean build(){return action==Action.BUILD;}
        boolean placed(){return action==Action.PLACED;}
        boolean accepts(Tile tile){return tile==Tile.OPEN||dig()&&tile==Tile.ROCK||build()&&tile==Tile.GAP;}
        Step afterPlacement(){
            if(!build())throw new IllegalStateException("support not planned");
            return new Step(dx,dy,dz,Action.PLACED);
        }
    }

    @FunctionalInterface
    interface Edge {
        boolean allows(Point from,Point to,Tile previous,Tile next);
    }

    private record Node(Point at,List<Step> path,int digs,int builds) {}
    private record State(Point at,int digs,int builds) {}

    static int allowance(int carried,boolean bridgesReady){
        return bridgesReady?Math.min(MAX_SUPPORTS,Math.max(0,carried-MineProspecting.RESERVE)):0;
    }
    // Shared by all ores considered in one portal scan. Materials are charged
    // only for real placements. Alternate candidate routes share the same stock.
    static final class Budget {
        private int left=MAX_PROBES;
        private final int supports;
        Budget(int carried,boolean ready){supports=allowance(carried,ready);}
        boolean exhausted(){return left==0;}
        int used(){return MAX_PROBES-left;}
        Tile inspect(Point p,Function<Point,Tile> probe){
            if(exhausted())return Tile.LIMIT;
            left--;
            return probe.apply(p);
        }
    }

    // A small rolling cache is only a search hint, never permission to edit.
    // LIMIT is not terrain and must not survive the current budget.
    static final class Memo {
        private final HashMap<Point,Tile> tiles=new HashMap<>();
        private long until;
        void renew(long now){
            if(now>=until){tiles.clear();until=now+120_000L;}
        }
        Tile inspect(Point p,Budget budget,Function<Point,Tile> probe){
            Tile old=tiles.get(p);
            if(old!=null)return old;
            Tile tile=budget.inspect(p,probe);
            if(tile!=Tile.LIMIT&&tiles.size()<512)tiles.put(p,tile);
            return tile;
        }
        void clear(){tiles.clear();until=0;}
    }
    // Failed geometry belongs to a physical stand and ore, not to the
    // portal used to reach it. Time-limited entries permit later terrain
    // changes and filter only directed planning, never visible harvesting.
    static final class Retry<T,S> {
        static final long PAIR_MS=15*60_000L, TARGET_MS=10*60_000L;
        static final int TARGET_LIMIT=6;
        private record Pair<T,S>(T target,S stand){}
        private record Window(long until,int failures){}
        private final java.util.LinkedHashMap<Pair<T,S>,Long> pairs=new java.util.LinkedHashMap<>();
        private final java.util.LinkedHashMap<T,Window> targets=new java.util.LinkedHashMap<>();
        boolean targetReady(T target,long now){
            Window w=targets.get(target);
            return w==null||now>=w.until()||w.failures()<TARGET_LIMIT;
        }
        boolean ready(T target,S stand,long now){
            return targetReady(target,now)&&now>=pairs.getOrDefault(new Pair<>(target,stand),0L);
        }
        void failed(T target,S stand,long now){
            var pair=new Pair<>(target,stand);
            pairs.remove(pair);pairs.put(pair,now+PAIR_MS);
            if(pairs.size()>4096)pairs.pollFirstEntry();
            Window w=targets.remove(target);
            targets.put(target,w==null||now>=w.until()?new Window(now+TARGET_MS,1):
                    new Window(w.until(),Math.min(TARGET_LIMIT,w.failures()+1)));
            if(targets.size()>512)targets.pollFirstEntry();
        }
    }
    static final class Rotation<K> {
        private final java.util.LinkedHashMap<K,Long> visits=new java.util.LinkedHashMap<>();
        private long sequence;
        long rank(K key){return visits.getOrDefault(key,0L);}
        Comparator<K> priority(java.util.function.ToIntFunction<K> value){
            return Comparator.<K>comparingLong(this::rank).thenComparing(Comparator.comparingInt(value).reversed());
        }
        void attempted(K key){
            visits.remove(key);visits.put(key,++sequence);
            if(visits.size()>4096)visits.pollFirstEntry();
        }
    }

    // Even a cached successful route must pass fresh checks before selection.
    static boolean recheck(List<Step> path,Function<Point,Tile> probe,Edge edge,Predicate<Point> visible){
        if(path.isEmpty())return false;
        Point from=new Point(0,0);
        Tile previous=Tile.OPEN;
        for(Step step:path){
            Point to=new Point(from.x()+step.dx(),from.y()+step.dy(),from.z()+step.dz());
            Tile next=probe.apply(to);
            if(!step.accepts(next)||!edge.allows(from,to,previous,next))return false;
            from=to;previous=next;
        }
        return previous==Tile.ROCK||visible.test(from);
    }

    // Lower bound to a wall stand or a position above/below the ore. One
    // horizontal move can also gain or lose exactly one level.
    private static int standDistance(int x,int y,int z){
        int horizontal=Math.abs(x)+Math.abs(z);
        int wall=Math.max(Math.abs(horizontal-1),Math.min(Math.abs(y),Math.abs(y-1)));
        int vertical=Math.max(horizontal,Math.min(Math.abs(y+1),Math.abs(y-2)));
        return Math.min(wall,vertical);
    }
    static boolean candidate(int x,int y,int z,int remaining){
        if(y< -MAX_STEPS-1||y>MAX_STEPS+2||remaining<1||x==0&&z==0
                ||Math.abs((long)x)>MAX_STEPS+1||Math.abs((long)z)>MAX_STEPS+1)return false;
        int distance=standDistance(x,y,z);
        return distance>0&&distance<=Math.min(remaining,MAX_STEPS);
    }

    // A second visit above or below the same column can put a support in
    // the headroom of the way back. Never fold a short approach over itself.
    private static boolean overlaps(Node node,Point next){
        int x=node.at().x(),z=node.at().z();
        for(int i=node.path().size()-1;i>=0;i--){
            Step step=node.path().get(i);
            x-=step.dx();z-=step.dz();
            if(x==next.x()&&z==next.z())return true;
        }
        return false;
    }

    static List<Step> find(int x,int y,int z,int remaining,Budget budget,Function<Point,Tile> probe,
                           Edge edge,Predicate<Point> visible){
        return find(x,y,z,remaining,budget,probe,edge,visible,null);
    }

    static List<Step> find(int x,int y,int z,int remaining,Budget budget,Function<Point,Tile> probe,
                           Edge edge,Predicate<Point> visible,Memo memo){
        if(!candidate(x,y,z,remaining)||budget.exhausted())return List.of();
        int limit=Math.min(remaining,MAX_STEPS);
        Point origin=new Point(0,0);
        var terrain=new HashMap<Point,Tile>();
        terrain.put(origin,Tile.OPEN);
        Function<Point,Tile> tile=p->terrain.computeIfAbsent(p,q->memo==null?budget.inspect(q,probe):memo.inspect(q,budget,probe));

        // Preserve the cheap straight excavation check for enclosed level rock.
        var direct=MineProspecting.vein(x,y,z,remaining);
        if(direct!=null){
            var line=new ArrayList<Step>();
            boolean clear=MineProspecting.clearable(direct,i->{
                Point at=new Point(direct.dx()*i,direct.dz()*i);
                Point from=new Point(at.x()-direct.dx(),at.z()-direct.dz());
                Tile t=tile.apply(at);
                if((t!=Tile.OPEN&&t!=Tile.ROCK)||!edge.allows(from,at,tile.apply(from),t))
                    return MineProspecting.Column.BLOCKED;
                line.add(new Step(direct.dx(),direct.dz(),t==Tile.ROCK));
                return t.column();
            });
            if(clear&&(line.getLast().dig()||visible.test(new Point(direct.dx()*direct.steps(),direct.dz()*direct.steps()))))
                return List.copyOf(line);
        }

        // Try existing stairs before paid changes. Keep separate visits with
        // different remaining supplies. Search and terrain reads are both bounded.
        var queue=new PriorityQueue<Node>(Comparator.comparingInt((Node n)->n.digs()+n.builds())
                .thenComparingInt(n->n.path().size()+standDistance(x-n.at().x(),y-n.at().y(),z-n.at().z()))
                .thenComparingInt(n->n.path().size()).thenComparingInt(n->Math.abs(n.at().y()))
                .thenComparingInt(n->n.at().y()).thenComparingInt(n->n.at().x()).thenComparingInt(n->n.at().z()));
        var shortest=new HashMap<State,Integer>();
        queue.add(new Node(origin,List.of(),0,0));
        int expanded=0;
        while(!queue.isEmpty()&&expanded<(memo==null?MAX_PROBES:MAX_PROBES*4)){
            Node node=queue.remove();
            Point at=node.at();
            int depth=node.path().size();
            State key=new State(at,node.digs(),node.builds());
            if(shortest.getOrDefault(key,Integer.MAX_VALUE)<=depth)continue;
            shortest.put(key,depth);
            expanded++;
            int dx=x-at.x(),dy=y-at.y(),dz=z-at.z();
            Tile previous=tile.apply(at);
            if(depth>0&&(previous==Tile.ROCK?standDistance(dx,dy,dz)==0
                    :OreSurvey.inRange(dx,dy+.5-1.62,dz,3)&&visible.test(at)))return node.path();
            if(depth>=limit)continue;
            for(int[] d:SIDES)for(int rise:HEIGHTS){
                Point next=new Point(at.x()+d[0],at.y()+rise,at.z()+d[1]);
                int rx=x-next.x(),ry=y-next.y(),rz=z-next.z();
                if((rx==0&&rz==0&&(ry==0||ry==1))||overlaps(node,next))continue;
                int distance=standDistance(rx,ry,rz);
                if(distance>limit-depth-1&&!OreSurvey.inRange(rx,ry+.5-1.62,rz,3))continue;
                Tile t=tile.apply(next);
                if(t!=Tile.OPEN&&t!=Tile.ROCK&&t!=Tile.GAP)continue;
                int digs=node.digs()+(t==Tile.ROCK?1:0),builds=node.builds()+(t==Tile.GAP?1:0);
                if(digs>MineProspecting.MAX_STEPS||builds>budget.supports
                        ||shortest.getOrDefault(new State(next,digs,builds),Integer.MAX_VALUE)<=depth+1
                        ||!edge.allows(at,next,previous,t))continue;
                var steps=new ArrayList<>(node.path());
                steps.add(new Step(d[0],rise,d[1],t==Tile.GAP?Action.BUILD:t==Tile.ROCK?Action.DIG:Action.WALK));
                queue.add(new Node(next,List.copyOf(steps),digs,builds));
            }
        }
        return List.of();
    }
}
