package com.holovin.vitia.runtime;
import java.util.*;

/** Trusted Paper observation, not an instruction to traverse an edge. */
public final class RouteRevalidation {
    private RouteRevalidation(){}
    public record Evidence(String character,String world,RoutePlanner.Edge edge,long observedAt,boolean forward,boolean reverse){
        public Evidence{
            Objects.requireNonNull(character);Objects.requireNonNull(world);Objects.requireNonNull(edge);
            if(character.isBlank()||!id(world)||!id(edge.from())||!id(edge.to())||edge.from().equals(edge.to())||observedAt<0)
                throw new IllegalArgumentException("invalid route observation");
        }
        public boolean fresh(long now){return forward&&reverse&&now>=observedAt&&now-observedAt<3000;}
    }
    private static boolean id(String s){return s.matches("[0-9a-f]{64}");}
}
