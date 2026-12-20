package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import java.util.ArrayList;
import java.util.Map;

/** Renewable resource jobs; normal Minecraft random ticks control plant growth. */
final class RenewalBrain {
    private static final Material[] SAPLINGS={Material.OAK_SAPLING,Material.BIRCH_SAPLING,
        Material.SPRUCE_SAPLING,Material.JUNGLE_SAPLING,Material.ACACIA_SAPLING,Material.CHERRY_SAPLING};
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private Location target,stand,deferred;
    private Material expected,planting;
    private int cooldown,work,deferTicks,treesPlanted,orchardPlots,orchardSoilPrepared;
    private boolean soilPrep;
    private long nextSaplingSurvey;
    private int saplingSurveys,saplingLeavesCut;
    private long nextOrchardScan;
    private String orchardState="awaiting survey";
    private String state="idle";

    String describe(){return "Renewal: "+state+" | Trees planted: "+treesPlanted+" | Orchard occupied plots: "+orchardPlots+" | Orchard soil prepared: "+orchardSoilPrepared+" | Orchard: "+orchardState+" | Sapling surveys/leaves cut: "+saplingSurveys+"/"+saplingLeavesCut;}
    void interrupt(){work=0;}
    void reset(){target=null;stand=null;deferred=null;expected=null;planting=null;
        cooldown=0;work=0;deferTicks=0;treesPlanted=0;soilPrep=false;orchardSoilPrepared=0;nextSaplingSurvey=0;saplingSurveys=0;saplingLeavesCut=0;state="idle";}

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home,boolean foodOnly){
        if(foodOnly&&target!=null&&(soilPrep||planting!=null||(expected!=Material.SHORT_GRASS&&expected!=Material.FERN))){target=null;stand=null;planting=null;soilPrep=false;work=0;}
        if(deferTicks>0 && --deferTicks==0) deferred=null;
        if(cooldown>0){cooldown--;return false;}
        Location here=body.getLocation();
        if(home==null || !home.getWorld().equals(here.getWorld())) return false;
        if(target==null){
            if(!foodOnly){
                boolean carried=false;for(Material m:SAPLINGS)if(bag.count(m)>0){carried=true;break;}
                if(!carried&&bag.usedSlots()<=23)for(Material m:SAPLINGS)if(nav.storedSupply(m)>0&&nav.fetchSupply(body,bag,m,2))return true;
            }
            if(bag.count(Material.WHEAT)>=7 && bag.foodReserve()<32
                    && bag.craft(Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD,1))){
                state="crafted bread";nav.setWorkState(state);cooldown=40;return true;
            }
            if(!choose(here,home,nav,bag,foodOnly)){cooldown=30;return false;}
        }
        if((soilPrep?!soilPreparationValid(target,nav,home):!valid(target,expected,planting)||planting!=null&&!plantingAllowed(target,nav,home))||!nav.canStand(stand)){abandon();return false;}
        if(soilPrep&&bag.count(Material.DIRT)==0){if(nav.fetchSupply(body,bag,Material.DIRT,1))return true;abandon();return false;}
        if(here.distanceSquared(stand)>.12){
            work=0;state="walking to renewable resource";
            if(nav.approachProject(body,stand)){nav.setWorkState(state);return true;}
            abandon();return false;
        }
        if(!visible(body.getEyeLocation(),target)){abandon();return false;}
        state=soilPrep?"preparing supported orchard soil":planting==null?"gathering seeds or saplings":"planting tree";
        nav.setWorkState(state);
        if(++work<10)return true;
        Block block=target.getBlock();
        if(soilPrep){
            // Preserve a solid floor. Exchange one real dirt block for the
            // original sand; no unsupported terrain, water or crop edits.
            if(!soilPreparationValid(target,nav,home)||!bag.craft(Map.of(Material.DIRT,1),new ItemStack(block.getType(),1))){abandon();return false;}
            block.setType(Material.DIRT,false);nav.groundsEdited(block);orchardSoilPrepared++;orchardState="prepared stable soil";state=orchardState;
        }else if(planting!=null){
            BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),
                    block.getX()+1,block.getY()+1,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box)){abandon();return false;}
            for(var entity:body.getNearbyEntities(4,4,4))
                if(entity instanceof LivingEntity && entity.getBoundingBox().overlaps(box)){
                    abandon();return false;
                }
            if(!bag.consumePlain(planting,1)){abandon();return false;}
            block.setType(planting,false);nav.groundsEdited(block);treesPlanted++;state="planted "+planting.name();
        }else{
            if(usefulLeaves(expected)&&(!nav.orchardEditAllowed(target,home)||!(block.getBlockData() instanceof org.bukkit.block.data.type.Leaves leaves)||leaves.isPersistent())){abandon();return false;}
            var drops=new ArrayList<>(block.getDrops());
            if(!drops.isEmpty()&&!bag.addAll(drops)){abandon();return false;}
            block.setType(Material.AIR,true);
            if(usefulLeaves(expected))saplingLeavesCut++;
            state=drops.isEmpty()?"searched vegetation; no drops":"collected vegetation drops";
        }
        nav.setWorkState(state);target=null;stand=null;planting=null;soilPrep=false;work=0;cooldown=20;nextOrchardScan=0;return true;
    }

    private void abandon(){deferred=target;deferTicks=180;target=null;stand=null;planting=null;soilPrep=false;
        work=0;cooldown=30;state="looking for accessible resources";}

    private boolean choose(Location here,Location home,WanderController nav,Backpack bag,boolean foodOnly){
        World w=here.getWorld();
        Material seedling=null;
        for(Material m:SAPLINGS)if(bag.count(m)>0){seedling=m;break;}
        boolean needSeeds=bag.count(Material.WHEAT_SEEDS)<FarmingBrain.SEED_RESERVE;
        boolean needSaplings=seedling==null;
        double best=Double.POSITIVE_INFINITY;
        // Stable home-relative planting grid; the world persists actual trees.
        if(!foodOnly&&System.currentTimeMillis()>=nextOrchardScan){
            nextOrchardScan=System.currentTimeMillis()+2500;orchardPlots=0;
            for(int dx=-15;dx<=15;dx+=5)for(int dz=-15;dz<=15;dz+=5){
                if(!SupplyPolicy.orchardPlot(dx,dz))continue;
                int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int dy=-1;dy<=1;dy++){
                    int y=home.getBlockY()+dy;
                    if(y<=w.getMinHeight()||y+5>=w.getMaxHeight())continue;
                    Block b=w.getBlockAt(x,y,z);Material type=b.getType();
                    if(type.name().endsWith("_SAPLING")||type.name().endsWith("_LOG")){orchardPlots++;break;}
                    if(seedling!=null&&type.isAir()&&!b.getLocation().equals(deferred)&&valid(b.getLocation(),type,seedling)&&plantingAllowed(b.getLocation(),nav,home)&&spaced(b.getLocation()))
                        best=consider(b.getLocation(),type,seedling,here,nav,best);
                }
            }
            if(target!=null){orchardState="planting spaced home orchard";return true;}
            // The rigid grid can all lie over water or the established
            // garden. Inspect actual reversible walking stands instead.
            if(seedling!=null&&chooseFlexiblePlot(here,home,nav,bag,seedling)){orchardState=soilPrep?"preparing a reachable orchard plot":"planting reachable alternate orchard plot";return true;}
            orchardState=seedling==null?"needs real saplings":"no reachable safe orchard plot or soil";
        }
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++){
            int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-1;dy<=3;dy++){
                int y=here.getBlockY()+dy;
                if(y<=w.getMinHeight()||y>=w.getMaxHeight())continue;
                Block block=w.getBlockAt(x,y,z);Location p=block.getLocation();
                if(p.equals(deferred))continue;
                Material m=block.getType();
                if((needSeeds&&(m==Material.SHORT_GRASS||m==Material.FERN))||(!foodOnly&&needSaplings&&usefulLeaves(m)&&nav.orchardEditAllowed(p,home)&&block.getBlockData() instanceof org.bukkit.block.data.type.Leaves leaves&&!leaves.isPersistent()))
                    best=consider(p,m,null,here,nav,best);
                // Planting is confined to the stable orchard grid above.
            }
        }
        if(target==null&&!foodOnly&&needSaplings&&bag.usedSlots()<=23&&System.currentTimeMillis()>=nextSaplingSurvey){
            nextSaplingSurvey=System.currentTimeMillis()+10000;saplingSurveys++;
            chooseReachableLeaves(here,home,nav);
        }
        if(target==null)state="waiting for vegetation or planting space";
        return target!=null;
    }

    // Search reachable stands rather than repeatedly inspecting only the current position.
    private void chooseReachableLeaves(Location here,Location home,WanderController nav){
        int checked=0;double best=Double.POSITIVE_INFINITY;
        java.util.Set<Location> seen=new java.util.HashSet<>();
        for(Location walking:nav.gardenReachable(here)){
            if(++checked>320)break;
            if(walking.distanceSquared(home)>32*32)continue;
            for(int[] d:SIDES)for(int h=0;h<=3;h++){
                Location p=walking.clone().add(d[0],h,d[1]).getBlock().getLocation();
                World w=p.getWorld();
                if(p.getBlockY()<w.getMinHeight()||p.getBlockY()>=w.getMaxHeight()
                        ||!w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||!seen.add(p)||p.equals(deferred))continue;
                Block b=p.getBlock();
                if(!usefulLeaves(b.getType())||!(b.getBlockData() instanceof org.bukkit.block.data.type.Leaves leaves)
                        ||leaves.isPersistent()||!nav.orchardEditAllowed(p,home))continue;
                best=consider(p,b.getType(),null,here,nav,best);
            }
        }
        if(target!=null)orchardState="recovering saplings from reachable natural leaves";
    }

    private boolean chooseFlexiblePlot(Location here,Location home,WanderController nav,Backpack bag,Material seedling){
        int checked=0;double best=Double.POSITIVE_INFINITY;
        java.util.Set<Location> seen=new java.util.HashSet<>();
        for(Location walking:nav.projectStands(here)){
            if(++checked>480)break;
            for(int[] d:SIDES){
                Location p=walking.clone().add(d[0],0,d[1]).getBlock().getLocation();
                if(!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||!seen.add(p)||p.equals(deferred))continue;
                if(!SupplyPolicy.orchardFallback(p.getBlockX()-home.getBlockX(),p.getBlockZ()-home.getBlockZ(),p.getBlockY()-home.getBlockY())
                        ||!plantingAllowed(p,nav,home)||!spaced(p))continue;
                Material type=p.getBlock().getType();
                if(valid(p,type,seedling))best=consider(p,type,seedling,here,nav,best);
            }
        }
        if(target!=null)return true;
        if(bag.count(Material.DIRT)==0&&nav.storedSupply(Material.DIRT)==0)return false;
        for(Location p:seen){
            if(!SupplyPolicy.orchardFallback(p.getBlockX()-home.getBlockX(),p.getBlockZ()-home.getBlockZ(),p.getBlockY()-home.getBlockY())
                    ||!plantingAllowed(p,nav,home)||!spaced(p))continue;
            Location floor=p.clone().add(0,-1,0);
            if(floor.equals(deferred)||!soilPreparationValid(floor,nav,home))continue;
            double prior=best;
            best=consider(floor,floor.getBlock().getType(),null,here,nav,best);
            if(best<prior)soilPrep=true;
        }
        return target!=null;
    }
    private static boolean spaced(Location p){
        World w=p.getWorld();
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){
            int x=p.getBlockX()+dx,z=p.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))return false;
            for(int dy=-1;dy<=2;dy++){
                Material t=w.getBlockAt(x,p.getBlockY()+dy,z).getType();
                if(t.name().endsWith("_SAPLING")||t.name().endsWith("_LOG"))return false;
            }
        }
        return true;
    }
    private static boolean clearCrown(Location p){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y+5>=w.getMaxHeight())return false;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(!w.isChunkLoaded((x+dx)>>4,(z+dz)>>4))return false;
            for(int h=0;h<=5;h++)if(!w.getBlockAt(x+dx,y+h,z+dz).getType().isAir())return false;
        }
        return true;
    }
    private static boolean soilPreparationValid(Location floor,WanderController nav,Location home){
        World w=floor.getWorld();int x=floor.getBlockX(),y=floor.getBlockY(),z=floor.getBlockZ();
        if(y<=w.getMinHeight()||!w.isChunkLoaded(x>>4,z>>4)||!nav.orchardEditAllowed(floor,home))return false;
        Material t=floor.getBlock().getType(),base=floor.clone().add(0,-1,0).getBlock().getType();
        if(t!=Material.SAND&&t!=Material.RED_SAND||!base.isOccluding()||base.hasGravity())return false;
        Location p=floor.clone().add(0,1,0);
        return plantingAllowed(p,nav,home)&&spaced(p)&&clearCrown(p);
    }
    private double consider(Location p,Material current,Material sapling,Location here,WanderController nav,double best){
        for(int[] d:SIDES)for(int h=-2;h<=1;h++){
            Location next=p.clone().add(d[0]+.5,h,d[1]+.5);
            double score=here.distanceSquared(next)+(sapling==null?4:0);
            if(score>=best||!nav.canStand(next)||nav.targetDeferred(next,false)||!visible(next.clone().add(0,1.62,0),p)||nav.timberDistance(here,next)==Integer.MAX_VALUE)continue;
            best=score;target=p;stand=next;expected=current;planting=sapling;soilPrep=false;
        }
        return best;
    }

    private static boolean plantingAllowed(Location p,WanderController nav,Location home){
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            Location q=p.clone().add(dx,0,dz);
            if(!q.getWorld().isChunkLoaded(q.getBlockX()>>4,q.getBlockZ()>>4)||!nav.orchardEditAllowed(q,home))return false;
            if(q.clone().add(0,-1,0).getBlock().getType()==Material.FARMLAND)return false;
        }
        return true;
    }
    private static boolean usefulLeaves(Material m){
        return switch(m){
            case OAK_LEAVES,BIRCH_LEAVES,SPRUCE_LEAVES,JUNGLE_LEAVES,ACACIA_LEAVES,CHERRY_LEAVES->true;
            default->false;
        };
    }

    private static boolean valid(Location p,Material expected,Material sapling){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(p.getBlock().getType()!=expected)return false;
        if(sapling==null)return usefulLeaves(expected)||expected==Material.SHORT_GRASS||expected==Material.FERN;
        if(!expected.isAir()||y+5>=w.getMaxHeight())return false;
        Material soil=w.getBlockAt(x,y-1,z).getType();
        if(soil!=Material.GRASS_BLOCK&&soil!=Material.DIRT&&soil!=Material.PODZOL&&soil!=Material.COARSE_DIRT)return false;
        for(int a=-1;a<=1;a++)for(int c=-1;c<=1;c++){
            if(!w.isChunkLoaded((x+a)>>4,(z+c)>>4))return false;
            for(int h=0;h<=5;h++)if(!w.getBlockAt(x+a,y+h,z+c).getType().isAir())return false;
        }
        return true;
    }

    private static boolean visible(Location eye,Location point){
        World w=eye.getWorld();
        if(!w.equals(point.getWorld()))return false;
        Vector delta=point.clone().add(.5,.5,.5).toVector().subtract(eye.toVector());
        double distance=delta.length();
        if(distance<.01||distance>3.0)return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit==null||(hit.getHitBlock()!=null&&hit.getHitBlock().getLocation().equals(point));
    }
}
