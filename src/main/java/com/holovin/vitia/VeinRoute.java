package com.holovin.vitia;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/** A short level approach to one confirmed ore. Only the recorded rock columns can be cut. */
final class VeinRoute {
    static final int MAX_STEPS=MineProspecting.MAX_STEPS+2;
    static final int MAX_PROBES=MineProspecting.MAX_LANE_CHECKS*MineProspecting.MAX_STEPS;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};

    enum Tile {
        OPEN, ROCK, UNLOADED, HAZARD, PROTECTED, FLOOR, ROOF, UNSAFE_CUT, DEFERRED, LIMIT;
        MineProspecting.Column column(){
            return switch(this){
                case OPEN -> MineProspecting.Column.OPEN;
                case ROCK -> MineProspecting.Column.ROCK;
                default -> MineProspecting.Column.BLOCKED;
            };
        }
    }
    record Point(int x,int z) {}
    record Step(int dx,int dz,boolean dig) {
        Step {
            if(Math.abs((long)dx)+Math.abs((long)dz)!=1)throw new IllegalArgumentException("non-cardinal vein step");
        }
        boolean accepts(Tile tile){return tile==Tile.OPEN||dig&&tile==Tile.ROCK;}
    }
    private record Node(Point at,List<Step> path,int digs) {}

    // One shared allowance across the entire portal scan, including rejected ores.
    static final class Budget {
        private int left=MAX_PROBES;
        boolean exhausted(){return left==0;}
        Tile inspect(Point p,Function<Point,Tile> probe){
            if(exhausted())return Tile.LIMIT;
            left--;
            return probe.apply(p);
        }
    }

    private static int standDistance(int x,int y,int z){
        int distance=Math.abs(x)+Math.abs(z);
        return y==0||y==1?Math.abs(distance-1):distance;
    }
    static boolean candidate(int x,int y,int z,int remaining){
        if(y< -1||y>2||remaining<1||x==0&&z==0||Math.abs((long)x)>MAX_STEPS+1||Math.abs((long)z)>MAX_STEPS+1)return false;
        int distance=standDistance(x,y,z);
        return distance>0&&distance<=Math.min(remaining,MAX_STEPS);
    }

    // The final wall face must be adjacent, or the ore directly above/below.
    // An earlier open stand can finish the job if it already has a real ray.
    static List<Step> find(int x,int y,int z,int remaining,Budget budget,Function<Point,Tile> probe,
                           BiPredicate<Point,Point> edge,Predicate<Point> visible){
        if(!candidate(x,y,z,remaining)||budget.exhausted())return List.of();
        int limit=Math.min(remaining,MAX_STEPS);
        Point origin=new Point(0,0);
        var terrain=new HashMap<Point,Tile>();
        terrain.put(origin,Tile.OPEN);
        Function<Point,Tile> tile=p->terrain.computeIfAbsent(p,q->budget.inspect(q,probe));

        // Keep the old cheap straight check. A rejected lane only rules out that lane.
        var direct=MineProspecting.vein(x,y,z,remaining);
        if(direct!=null){
            var line=new ArrayList<Step>();
            boolean clear=MineProspecting.clearable(direct,i->{
                Point at=new Point(direct.dx()*i,direct.dz()*i);
                Point from=new Point(at.x()-direct.dx(),at.z()-direct.dz());
                Tile t=tile.apply(at);
                if((t!=Tile.OPEN&&t!=Tile.ROCK)||!edge.test(from,at))return MineProspecting.Column.BLOCKED;
                line.add(new Step(direct.dx(),direct.dz(),t==Tile.ROCK));
                return t.column();
            });
            if(clear&&(line.getLast().dig()||visible.test(new Point(direct.dx()*direct.steps(),direct.dz()*direct.steps()))))
                return List.copyOf(line);
        }

        // A shorter, more expensive arrival may still fit the exit budget when
        // a cheaper detour cannot. Keep that case while eliminating all loops.
        var queue=new PriorityQueue<Node>(Comparator.comparingInt(Node::digs)
                .thenComparingInt(n->n.path().size())
                .thenComparingInt(n->standDistance(x-n.at().x(),y,z-n.at().z()))
                .thenComparingInt(n->n.at().x()).thenComparingInt(n->n.at().z()));
        var shortest=new HashMap<Point,Integer>();
        queue.add(new Node(origin,List.of(),0));
        while(!queue.isEmpty()){
            Node node=queue.remove();
            Point at=node.at();
            int depth=node.path().size();
            if(shortest.getOrDefault(at,Integer.MAX_VALUE)<=depth)continue;
            shortest.put(at,depth);
            int dx=x-at.x(),dz=z-at.z();
            if(depth>0&&(tile.apply(at)==Tile.ROCK?standDistance(dx,y,dz)==0
                    :OreSurvey.inRange(dx,y+.5-1.62,dz,3)&&visible.test(at)))return node.path();
            if(depth>=limit)continue;
            for(int[] d:SIDES){
                Point next=new Point(at.x()+d[0],at.z()+d[1]);
                if(shortest.getOrDefault(next,Integer.MAX_VALUE)<=depth+1
                        ||standDistance(x-next.x(),y,z-next.z())>limit-depth-1
                        ||(y==0||y==1)&&next.x()==x&&next.z()==z)continue;
                Tile t=tile.apply(next);
                if(t!=Tile.OPEN&&t!=Tile.ROCK||!edge.test(at,next))continue;
                int digs=node.digs()+(t==Tile.ROCK?1:0);
                if(digs>MineProspecting.MAX_STEPS)continue;
                var steps=new ArrayList<>(node.path());
                steps.add(new Step(d[0],d[1],t==Tile.ROCK));
                queue.add(new Node(next,List.copyOf(steps),digs));
            }
        }
        return List.of();
    }
}
