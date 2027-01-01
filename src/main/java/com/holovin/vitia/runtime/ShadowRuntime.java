package com.holovin.vitia.runtime;

import java.io.*;
import java.util.*;

/** Offline/stream shadow runtime; dispatch requires explicit configuration and bridge permission. */
public final class ShadowRuntime {
    // FORBIDDEN is returned before journal reservation or send; it cannot own
    // the body. Pending/uncertain deliveries must still block navigation.
    static boolean navigationMayFollowCraft(String status){
        return Set.of("IDLE","DISABLED","FORBIDDEN").contains(status);
    }
    // Keep idle/invalid polling bounded. A resolved receipt warrants one quick fresh read.
    static long pollDelay(String navigation,String health){
        return health.equals("FRESH")&&navigation.equals("RESOLVED")?100:500;
    }
    private static final long MAX_AGE=3000;
    private static final Set<String> OBSERVABLE=Set.of("body.alive","body.health.ready","body.food.ready",
        "inventory.food.reserve30","inventory.free6","inventory.iron","inventory.stick","inventory.crafting_table");
    private ShadowRuntime(){}
    public record Assessment(String status,Set<String> goal,List<String> hypotheticalSteps,Set<String> observe){
        public Assessment {goal=Set.copyOf(goal);hypotheticalSteps=List.copyOf(hypotheticalSteps);observe=Set.copyOf(observe);}
    }
    public static Assessment assess(BridgeContract.Snapshot snapshot,long now){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=MAX_AGE)
            return new Assessment("STALE_OR_INCOMPATIBLE",Set.of(),List.of(),Set.of());
        var world=snapshot.world();
        if(world.truth("body.alive",now)!=WorldModel.Truth.PRESENT)
            return new Assessment("BODY_UNAVAILABLE",Set.of(),List.of(),Set.of("body.alive"));
        if(snapshot.permitted().contains(InventorySkills.DEFEND)&&world.truth("defense.melee.reachable",now)==WorldModel.Truth.PRESENT)
            return new Assessment("READY",Set.of("defense.strike.completed"),List.of(InventorySkills.DEFEND),Set.of());
        if(snapshot.permitted().contains(InventorySkills.EAT_BREAD)&&world.truth("inventory.bread",now)==WorldModel.Truth.PRESENT
                &&world.truth("body.food.ready",now)==WorldModel.Truth.ABSENT)
            return new Assessment("FOOD_READY",Set.of("body.food.improved"),List.of(InventorySkills.EAT_BREAD),Set.of());
        if(world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
                &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
                &&world.truth("inventory.food.reserve30",now)==WorldModel.Truth.PRESENT
                &&world.truth("inventory.free6",now)==WorldModel.Truth.ABSENT
                &&world.truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT
                &&snapshot.permitted().contains(InventorySkills.STOW)
                &&(world.truth("body.sheltered",now)==WorldModel.Truth.PRESENT
                    ||world.truth("home.return.window",now)!=WorldModel.Truth.PRESENT))
            return new Assessment("CAPACITY_PREPARATION",Set.of("work.storage.transferred"),List.of(InventorySkills.STOW),Set.of());
        for(String skill:List.of(InventorySkills.HOME_DOOR,InventorySkills.HOME_LIGHT)){
            String requirement=skill.equals(InventorySkills.HOME_DOOR)?"home.door.reachable":"home.light.reachable";
            if(snapshot.permitted().contains(skill)&&world.truth(requirement,now)==WorldModel.Truth.PRESENT)
                return new Assessment(skill.equals(InventorySkills.HOME_DOOR)&&world.truth(FoodAccess.DOOR,now)==WorldModel.Truth.PRESENT?"FOOD_DOOR":"READY",Set.of(skill.equals(InventorySkills.HOME_DOOR)?"home.door.changed":"home.light.placed"),List.of(skill),Set.of());
        }
        if(snapshot.permitted().contains(InventorySkills.REFUGE_OPEN)&&world.truth("refuge.open.reachable",now)==WorldModel.Truth.PRESENT)
            return new Assessment("READY",Set.of("refuge.exit.progress"),List.of(InventorySkills.REFUGE_OPEN),Set.of());
        if(snapshot.permitted().contains(InventorySkills.REST)&&world.truth("refuge.rest.reachable",now)==WorldModel.Truth.PRESENT)
            return new Assessment("READY",Set.of("body.rest.interval"),List.of(InventorySkills.REST),Set.of());
        // Experimental goal selection, not a replacement for Intelligence.
        String target=world.truth("body.health.ready",now)!=WorldModel.Truth.PRESENT?"body.health.ready":
            world.truth("body.food.ready",now)!=WorldModel.Truth.PRESENT?"body.food.ready":
            world.truth("inventory.food.reserve30",now)!=WorldModel.Truth.PRESENT?"inventory.food.reserve30":"inventory.free6";
        // The first bread satisfies the symbolic recipe goal, but not the reserve.
        // Replan one verified recipe at a time from the actual inventory.
        if(IntelligenceIntent.daytimeProvisionNeeded(world,now)
                &&world.truth("inventory.bread",now)==WorldModel.Truth.PRESENT){
            var facts=world.facts(now);
            for(String skill:List.of(InventorySkills.CRAFT_BREAD,InventorySkills.PORTABLE_BREAD,
                    InventorySkills.TAKE_WHEAT,InventorySkills.HARVEST)){
                if(!snapshot.permitted().contains(skill))continue;
                if((skill.equals(InventorySkills.TAKE_WHEAT)||skill.equals(InventorySkills.HARVEST))
                        &&world.truth("inventory.wheat3",now)!=WorldModel.Truth.ABSENT)continue;
                if(InventorySkills.catalog().stream().anyMatch(a->a.id().equals(skill)&&facts.containsAll(a.requires())))
                    return new Assessment("FOOD_PROVISION",Set.of(IntelligenceIntent.foodReserveTarget(world,now)),List.of(skill),Set.of());
            }
            if(snapshot.permitted().contains(InventorySkills.STOW)
                    &&world.truth("inventory.bread_room",now)==WorldModel.Truth.ABSENT
                    &&world.truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT)
                return new Assessment("FOOD_STORAGE",Set.of("work.storage.transferred"),List.of(InventorySkills.STOW),Set.of());
            var preparation=minePreparation(snapshot,now);
            if(preparation.isPresent())return preparation.get();
            return new Assessment("FOOD_PROVISION_BLOCKED",Set.of(IntelligenceIntent.foodReserveTarget(world,now)),List.of(),Set.of());
        }
        // Food acquisition is an intermediate goal, not proof of restored hunger.
        if((world.truth("body.food.ready",now)==WorldModel.Truth.ABSENT||IntelligenceIntent.daytimeProvisionNeeded(world,now))
                &&world.truth("inventory.bread",now)==WorldModel.Truth.ABSENT){
            var food=ProblemSolver.solve(world,new SkillLibrary(world.character(),InventorySkills.catalog()),now,
                Set.of("inventory.bread"),snapshot.permitted().stream().filter(skill->skill.equals(InventorySkills.CRAFT_BREAD)||skill.equals(InventorySkills.PORTABLE_BREAD)).collect(java.util.stream.Collectors.toSet()),InventorySkills.observable(),128);
            // A reachable owned chest can supply the missing wheat for one recipe.
            // Replan after confirmed withdrawal; do not assume future crafting is available.
            if(food.steps().isEmpty()&&snapshot.permitted().contains(InventorySkills.TAKE_WHEAT)
                    &&world.truth("inventory.wheat3",now)==WorldModel.Truth.ABSENT
                    &&world.truth("storage.wheat_recipe.near",now)==WorldModel.Truth.PRESENT
                    &&world.truth("inventory.wheat_recipe_room",now)==WorldModel.Truth.PRESENT
                    &&world.truth("inventory.bread_room",now)==WorldModel.Truth.PRESENT)
                return new Assessment("FOOD_STORAGE",Set.of("inventory.wheat3"),List.of(InventorySkills.TAKE_WHEAT),Set.of());
            // Harvest is a verified intermediate action, not a promise of three wheat. Replan from the next observation.
            if(food.steps().isEmpty()&&snapshot.permitted().contains(InventorySkills.HARVEST)
                    &&world.truth("farm.wheat.reachable",now)==WorldModel.Truth.PRESENT
                    &&world.truth("inventory.wheat3",now)==WorldModel.Truth.ABSENT)
                return new Assessment("FOOD_HARVEST",Set.of("work.maintenance.completed"),List.of(InventorySkills.HARVEST),Set.of());
            if(food.steps().isEmpty()&&snapshot.permitted().contains(InventorySkills.STOW)
                    &&world.truth("inventory.bread_room",now)==WorldModel.Truth.ABSENT
                    &&world.truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT)
                return new Assessment("FOOD_STORAGE",Set.of("work.storage.transferred"),List.of(InventorySkills.STOW),Set.of());
            return new Assessment("FOOD_"+food.status().name(),Set.of("inventory.bread"),
                food.steps().stream().map(ActionPlanner.Action::id).toList(),food.observe());
        }
        var preparation=minePreparation(snapshot,now);
        if(preparation.isPresent())return preparation.get();
        // A verified one-stack deposit can create recipe space, not six free slots.
        boolean inventoryPressure=target.equals("inventory.free6")&&world.truth(target,now)==WorldModel.Truth.ABSENT;
        if(inventoryPressure&&world.truth("inventory.recipe_room3",now)==WorldModel.Truth.PRESENT){
            if(snapshot.permitted().contains(InventorySkills.STOW)&&world.truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT)
                return new Assessment("READY",Set.of("work.storage.transferred"),List.of(InventorySkills.STOW),Set.of());
            return new Assessment("CAPACITY_LIMITED",Set.of(target),List.of(),Set.of());
        }
        boolean recovery=inventoryPressure;
        if(recovery)target="inventory.recipe_room3";
        var goal=Set.of(target);
        // No physical skill catalog is assumed until the adapter exposes verified capabilities.
        var skills=new SkillLibrary(world.character(),recovery?InventorySkills.catalog():List.of());
        var decision=ProblemSolver.solve(world,skills,now,goal,recovery?Set.of(InventorySkills.STOW):Set.of(),recovery?InventorySkills.observable():OBSERVABLE,128);
        return new Assessment(decision.status().name(),goal,decision.steps().stream().map(ActionPlanner.Action::id).toList(),decision.observe());
    }
    static Optional<Assessment> minePreparation(BridgeContract.Snapshot snapshot,long now){
        var world=snapshot.world();
        if(world.truth("body.sheltered",now)!=WorldModel.Truth.PRESENT&&!PreparationAccess.window(world,now)
                ||world.truth("body.health.ready",now)!=WorldModel.Truth.PRESENT
                ||world.truth("body.food.ready",now)!=WorldModel.Truth.PRESENT
                ||world.truth("inventory.pick.worn",now)!=WorldModel.Truth.PRESENT)return Optional.empty();
        for(String skill:List.of(InventorySkills.RENEW_PICK,InventorySkills.TAKE_STICKS,InventorySkills.TAKE_IRON,InventorySkills.STICKS,InventorySkills.BAMBOO_STICKS,InventorySkills.TAKE_BAMBOO,InventorySkills.PLANKS)){
            if(!snapshot.permitted().contains(skill))continue;
            if(skill.equals(InventorySkills.TAKE_BAMBOO)&&world.truth("inventory.bamboo4",now)!=WorldModel.Truth.ABSENT)continue;
            String missing=switch(skill){
                case InventorySkills.TAKE_STICKS,InventorySkills.STICKS,InventorySkills.BAMBOO_STICKS,InventorySkills.TAKE_BAMBOO -> "inventory.stick2";
                case InventorySkills.TAKE_IRON -> "inventory.iron3";
                case InventorySkills.PLANKS -> "inventory.oak_planks2";
                default -> null;
            };
            if(missing!=null&&world.truth(missing,now)!=WorldModel.Truth.ABSENT)continue;
            var action=InventorySkills.catalog().stream().filter(a->a.id().equals(skill)).findFirst().orElseThrow();
            if(world.facts(now).containsAll(action.requires()))return Optional.of(new Assessment("READY",Set.of("inventory.pick.ready"),List.of(skill),Set.of()));
        }
        return Optional.empty();
    }
    static boolean homeReturnMayFollow(BridgeContract.Snapshot snapshot,Assessment a,long now,String crafting){
        return navigationMayFollowCraft(crafting)&&(!a.status().startsWith("FOOD_")||mayYieldFood(snapshot,a,now));
    }
    static boolean mayYieldFood(BridgeContract.Snapshot snapshot,Assessment a,long now){
        return a.status().startsWith("FOOD_")&&a.hypotheticalSteps().isEmpty()
            &&snapshot.world().truth("body.alive",now)==WorldModel.Truth.PRESENT
            &&snapshot.world().truth("body.food.ready",now)==WorldModel.Truth.PRESENT
            &&snapshot.world().truth("body.health.ready",now)==WorldModel.Truth.PRESENT;
    }
    private static void watch(java.nio.file.Path path,RuntimeState state,java.nio.file.Path intentFile,RouteStore routes,NavigationDispatch dispatch,CraftDispatch craft) throws IOException,java.sql.SQLException {
        String previous=null;
        long nextHeartbeat=0, nextStatus=0;
        String previousHealth=null;
        while(!Thread.currentThread().isInterrupted()){
            String status;
            String health="WAITING";
            BridgeContract.Snapshot diagnosticSnapshot=null;
            RuntimeDiagnostics.Ipc ipc=RuntimeDiagnostics.Ipc.MISSING;
            int observedProtocol=-1;
            String diagnosticAssessment="WAITING_FOR_SNAPSHOT", diagnosticIntent=intentFile==null?"DISABLED":"NONE";
            String diagnosticMailbox="DISABLED", diagnosticNavigation="DISABLED", diagnosticCraft="DISABLED", diagnosticSpatial="DISABLED";
            try(var in=java.nio.file.Files.newInputStream(path)){
                var snapshot=BridgeCodec.snapshot(BridgeTransport.read(in));
                if(in.read()!=-1)throw new IOException("trailing frame data");
                long now=System.currentTimeMillis();
                var a=assess(snapshot,now);
                diagnosticSnapshot=snapshot;ipc=RuntimeDiagnostics.ipc(snapshot,now);
                health=a.status().equals("STALE_OR_INCOMPATIBLE")?"STALE":a.status().equals("BODY_UNAVAILABLE")?"BODY_UNAVAILABLE":"FRESH";
                String affordances="DISABLED";
                if(dispatch!=null&&craft!=null&&intentFile!=null){
                    try{affordances=CoreAffordanceMailbox.publish(path,intentFile,snapshot,now)?"PUBLISHED":"WAITING";}
                    catch(IOException|RuntimeException e){affordances="UNAVAILABLE";}
                }
                String routeLearning=routes==null?"DISABLED":"WAITING";
                String routeAdvice="DISABLED";
                int landmarksUpdated=0;
                if(routes!=null){
                    try{
                        routeLearning=RouteLearning.consume(snapshot,now,routes).name();
                        routeAdvice=RouteAdvice.assess(snapshot,now,routes).toString();
                        landmarksUpdated=LandmarkMemory.consume(snapshot,now,routes);
                    }catch(java.sql.SQLException|IllegalStateException|IllegalArgumentException e){
                        routeLearning="UNAVAILABLE";routeAdvice="UNAVAILABLE";
                    }
                }
                String missionObstacle="UNBOUND";
                String prerequisites="[]";
                String subgoals="[]";
                String activeSubgoal="NONE";
                String spatialMission=routes==null||intentFile==null?"DISABLED":"WAITING_FOR_INTENT";
                String navigation="DISABLED";
                String crafting="DISABLED";
                if(craft!=null){
                    try{crafting=craft.reconcile(snapshot,now);}
                    catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                }
                if(dispatch!=null){
                    try{navigation=dispatch.reconcile(snapshot,now).name();}
                    catch(IOException|java.sql.SQLException|RuntimeException e){navigation="UNAVAILABLE";}
                }
                if(craft!=null&&crafting.equals("IDLE")&&(navigation.equals("IDLE")||navigation.equals("DISABLED"))){
                    try{crafting=craft.dispatch(snapshot,a,System.currentTimeMillis());}
                    catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                }
                if(intentFile!=null&&!a.status().equals("STALE_OR_INCOMPATIBLE")&&!a.status().equals("BODY_UNAVAILABLE")){
                    try{
                        var currentMailbox=IntelligenceIntent.inspect(intentFile,now);
                        var requested=currentMailbox.intent();
                        diagnosticIntent=requested.map(i->i.goal().name()).orElse(currentMailbox.state().name());
                        var intent=requested;
                        boolean foodYield=false;
                        // Finish safe return steps before ordinary goals; an immediately executable
                        // food/defense transaction above still owns the body.
                        try{if(routes!=null&&dispatch!=null&&navigation.equals("IDLE")&&homeReturnMayFollow(snapshot,a,now,crafting)){
                            var returning=HomeReturn.request(snapshot,now);
                            if(returning.isPresent()){
                                var route=HomeReturn.plan(snapshot,now,routes);
                                spatialMission="HOME_RETURN_"+route.status();
                                if(!route.steps().isEmpty()){
                                    navigation=dispatch.dispatch(snapshot,returning.get(),route,System.currentTimeMillis()).name();
                                    if(!navigation.equals("IDLE")&&!navigation.equals("FORBIDDEN")){
                                        diagnosticIntent="HOME_RETURN";
                                        a=new Assessment("HOME_RETURN",Set.of("body.sheltered"),List.of(),Set.of());
                                        intent=Optional.empty();
                                    }
                                }
                            }
                        }
                        }catch(java.sql.SQLException|RuntimeException e){spatialMission="HOME_RETURN_UNAVAILABLE";}
                        if(a.status().startsWith("FOOD_")&&(intent.isEmpty()||intent.get().goal()!=IntelligenceIntent.Goal.EAT)){
                            var survival=IntelligenceIntent.survival(snapshot,now);
                            if(survival.isPresent())intent=survival;
                        }
                        if(intent.isPresent()&&routes!=null)spatialMission="BODY_NOT_READY";
                        if(intent.isPresent()&&intent.get().goal()==IntelligenceIntent.Goal.EAT
                                &&a.status().startsWith("FOOD_")&&a.hypotheticalSteps().isEmpty()
                                &&routes!=null&&dispatch!=null&&navigation.equals("IDLE")
                                &&navigationMayFollowCraft(crafting)){
                            try{
                                var spatial=SpatialMissionPlanner.plan(snapshot,intent.get(),now,routes);
                                spatialMission="FOOD_"+spatial.status()+":"+spatial.steps().size();
                                if(!spatial.steps().isEmpty())navigation=dispatch.dispatch(snapshot,intent.get(),spatial,System.currentTimeMillis()).name();
                                foodYield=spatial.steps().isEmpty()&&navigation.equals("IDLE")&&mayYieldFood(snapshot,a,now);
                            }catch(IOException|java.sql.SQLException|RuntimeException e){spatialMission="FOOD_ROUTE_UNAVAILABLE";}
                        }
                        // With no safe reserve route or executable food step, let the current
                        // Intelligence work order use only its existing physical permissions.
                        if(mayYieldFood(snapshot,a,now)&&navigation.equals("IDLE")&&navigationMayFollowCraft(crafting)
                                &&(intent.isEmpty()||!snapshot.permitted().contains(NavigationCommand.SKILL)))foodYield=true;
                        if(foodYield)intent=requested.filter(i->i.goal()!=IntelligenceIntent.Goal.EAT);
                        if(intent.isPresent()&&(!a.status().startsWith("FOOD_")||foodYield)&&snapshot.world().truth("body.health.ready",now)==WorldModel.Truth.PRESENT&&snapshot.world().truth("body.food.ready",now)==WorldModel.Truth.PRESENT){
                            var i=intent.get();
                            var binding=MissionObstacle.readBinding(snapshot,i,now);
                            var mission=MissionObstacle.assess(snapshot,i,binding,now,new EngineeringRanker.Policy(2,5,1,3));
                            missionObstacle=mission.status()+":"+mission.direction().map(Enum::name).orElse("-")+":"+mission.hypotheses().size();
                            var observable=new HashSet<>(OBSERVABLE);observable.addAll(InventorySkills.observable());
                            // Hypothetical recipe evaluation only; no bridge permission is granted.
                            var learned=new SkillLibrary(snapshot.world().character(),InventorySkills.catalog());
                            if(craft!=null){
                                try{learned=craft.learnedSkills(snapshot.world().character());}
                                catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                            }
                            var decision=IntentPlanner.plan(i,snapshot.world(),learned,now,InventorySkills.shadowSkills(),observable,128);
                            a=new Assessment("INTENT_"+decision.status().name(),IntentPlanner.goal(i.goal()),decision.steps().stream().map(ActionPlanner.Action::id).toList(),decision.observe());
                            if(decision.status()==ProblemSolver.Status.BLOCKED||decision.status()==ProblemSolver.Status.NEED_OBSERVATION)
                                {
                                prerequisites=PrerequisiteDiagnostics.explain(snapshot.world(),now,IntentPlanner.goal(i.goal()),InventorySkills.catalog()).toString();
                                var candidates=AutonomousSubgoals.find(snapshot.world(),now,IntentPlanner.goal(i.goal()),InventorySkills.catalog(),snapshot.permitted(),learned);
                                subgoals=candidates.toString();
                                if(craft!=null&&crafting.equals("IDLE")&&(navigation.equals("IDLE")||navigation.equals("DISABLED"))
                                        &&(i.goal()!=IntelligenceIntent.Goal.CRAFT||CraftOpportunity.next(snapshot,now).isEmpty())){
                                    var selected=AutonomousSubgoals.executable(candidates,snapshot.permitted());
                                    if(selected.isPresent()){
                                        activeSubgoal=selected.get().goal().toString();
                                        try{crafting=craft.dispatch(snapshot,selected.get(),System.currentTimeMillis());}
                                        catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                                    }
                                }
                            }
                            if(craft!=null&&crafting.equals("IDLE")&&(navigation.equals("IDLE")||navigation.equals("DISABLED"))){
                                if(i.goal()==IntelligenceIntent.Goal.CRAFT){
                                    var next=CraftOpportunity.next(snapshot,now);
                                    if(next.isPresent())a=new Assessment("INTENT_READY",IntentPlanner.goal(i.goal()),List.of(next.get()),Set.of());
                                }
                                try{crafting=craft.dispatch(snapshot,a,System.currentTimeMillis());}
                                catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                            }
                            if(routes!=null){
                                try{
                                    var spatial=SpatialMissionPlanner.plan(snapshot,i,now,routes);
                                    spatialMission=spatial.status()+":"+spatial.steps().size()+":"+spatial.rememberedTarget();
                                    if(!spatial.steps().isEmpty()&&navigationMayFollowCraft(crafting))
                                        a=new Assessment("INTENT_ROUTE_PLANNED",IntentPlanner.goal(i.goal()),List.of(),Set.of());
                                    if(craft!=null&&crafting.equals("IDLE")&&navigation.equals("IDLE")
                                            &&i.goal()==IntelligenceIntent.Goal.MINE&&spatial.steps().isEmpty()
                                            &&snapshot.permitted().contains(InventorySkills.EXCAVATE)
                                            &&snapshot.world().truth("mining.target.access",now)!=WorldModel.Truth.PRESENT){
                                        try{crafting=craft.dispatch(snapshot,new Assessment("READY",Set.of("work.excavation.completed"),List.of(InventorySkills.EXCAVATE),Set.of()),System.currentTimeMillis());}
                                        catch(IOException|java.sql.SQLException|RuntimeException e){crafting="UNAVAILABLE";}
                                    }
                                    if(dispatch!=null&&navigation.equals("IDLE")&&navigationMayFollowCraft(crafting)){
                                        try{navigation=dispatch.dispatch(snapshot,i,spatial,System.currentTimeMillis()).name();}
                                        catch(IOException|java.sql.SQLException|RuntimeException e){navigation="UNAVAILABLE";}
                                    }
                                }catch(java.sql.SQLException|IllegalArgumentException|IllegalStateException e){spatialMission="UNAVAILABLE";}
                            }
                        }
                    }catch(IOException e){diagnosticIntent="INVALID";spatialMission="INVALID_INTENT";a=new Assessment("INVALID_INTENT",Set.of(),List.of(),Set.of());}
                }
                if(state!=null&&!a.status().equals("STALE_OR_INCOMPATIBLE")){
                    state.save(new RuntimeState.Checkpoint(snapshot.world().character(),snapshot.session(),snapshot.world().revision(),snapshot.sampledAt(),a.status(),String.join(",",new TreeSet<>(a.goal()))));
                }
                diagnosticAssessment=a.status();diagnosticMailbox=affordances;diagnosticNavigation=navigation;diagnosticCraft=crafting;diagnosticSpatial=spatialMission;
                status="shadow status="+a.status()+" goal="+new TreeSet<>(a.goal())+" observe="+new TreeSet<>(a.observe())+" steps="+a.hypotheticalSteps()+" obstacles="+ObstacleDiagnostics.describe(snapshot,now)+" prerequisites="+prerequisites+" activeSubgoal="+activeSubgoal+" subgoals="+subgoals+" missionObstacle="+missionObstacle+" blockedHistory="+BlockedEdgeEvent.describe(snapshot.world(),now)+" routeLearning="+(routeLearning.equals("UNAVAILABLE")||routeLearning.equals("DISABLED")?routeLearning:"ACTIVE")+" affordances="+affordances+" routeAdvice="+routeAdvice+" spatialMission="+spatialMission+" navigation="+navigation+" craft="+crafting;
            }catch(java.nio.file.NoSuchFileException e){status="shadow status=WAITING_FOR_SNAPSHOT";}
            catch(BridgeTransport.IncompatibleVersionException e){status="shadow status=INVALID_SNAPSHOT";health="INVALID";ipc=RuntimeDiagnostics.Ipc.PROTOCOL_MISMATCH;observedProtocol=e.observed();}
            catch(IOException e){status="shadow status=INVALID_SNAPSHOT";health="INVALID";ipc=RuntimeDiagnostics.Ipc.INVALID;diagnosticSnapshot=null;}
            long heartbeatNow=System.currentTimeMillis();
            if(heartbeatNow>=nextHeartbeat){
                System.out.println("shadow heartbeat="+heartbeatNow+" sensor="+health);
                try{
                    if(diagnosticSnapshot!=null)ipc=RuntimeDiagnostics.ipc(diagnosticSnapshot,heartbeatNow);
                    var packet=RuntimeDiagnostics.sample(diagnosticSnapshot,observedProtocol,ipc,heartbeatNow,
                        diagnosticAssessment,diagnosticIntent,diagnosticMailbox,diagnosticNavigation,diagnosticCraft,diagnosticSpatial);
                    System.out.println("shadow diagnostics "+packet.encode().stripTrailing());
                    if(state!=null)RuntimeDiagnostics.publish(path,packet);
                }catch(IOException|RuntimeException e){System.err.println("CORE_DIAGNOSTICS_UNAVAILABLE");}
                nextHeartbeat=heartbeatNow+10000;
            }
            if(!health.equals(previousHealth)||(!status.equals(previous)&&heartbeatNow>=nextStatus)){
                System.out.println(status);previous=status;previousHealth=health;nextStatus=heartbeatNow+10000;
            }
            try{Thread.sleep(pollDelay(diagnosticNavigation,health));}catch(InterruptedException e){Thread.currentThread().interrupt();return;}
        }
    }
    public static void main(String[] args) throws IOException,java.sql.SQLException {
        if(args.length==1&&args[0].equals("--version")){System.out.println(RuntimeDiagnostics.version());return;}
        if(args.length==2&&args[0].equals("--watch")){
            watch(java.nio.file.Path.of(args[1]),null,null,null,null,null);return;
        }
        if(args.length==4&&args[0].equals("--watch")&&args[2].equals("--state")){
            try(var state=new RuntimeState(java.nio.file.Path.of(args[3]))){watch(java.nio.file.Path.of(args[1]),state,null,null,null,null);}return;
        }
        if(args.length==6&&args[0].equals("--watch")&&args[2].equals("--state")&&args[4].equals("--intent")){
            try(var state=new RuntimeState(java.nio.file.Path.of(args[3]))){watch(java.nio.file.Path.of(args[1]),state,java.nio.file.Path.of(args[5]),null,null,null);}return;
        }
        if(args.length==8&&args[0].equals("--watch")&&args[2].equals("--state")&&args[4].equals("--intent")&&args[6].equals("--routes")){
            var snapshot=java.nio.file.Path.of(args[1]);var statePath=java.nio.file.Path.of(args[3]);var intent=java.nio.file.Path.of(args[5]);var routePath=java.nio.file.Path.of(args[7]);
            if(routePath.toAbsolutePath().normalize().equals(statePath.toAbsolutePath().normalize()))throw new IllegalArgumentException("separate route database required");
            try(var state=new RuntimeState(statePath);var routes=new RouteStore(routePath)){watch(snapshot,state,intent,routes,null,null);}return;
        }
        if(args.length==14&&args[0].equals("--watch")&&args[2].equals("--state")&&args[4].equals("--intent")&&args[6].equals("--routes")&&args[8].equals("--navigation-journal")&&args[10].equals("--socket")&&args[12].equals("--feedback")){
            var snapshot=java.nio.file.Path.of(args[1]);var statePath=java.nio.file.Path.of(args[3]);var intent=java.nio.file.Path.of(args[5]);var routePath=java.nio.file.Path.of(args[7]);var journalPath=java.nio.file.Path.of(args[9]);
            if(java.util.stream.Stream.of(statePath,routePath,journalPath).map(p->p.toAbsolutePath().normalize()).distinct().count()!=3)throw new IllegalArgumentException("separate databases required");
            try(var state=new RuntimeState(statePath);var routes=new RouteStore(routePath);var journal=new NavigationJournal(journalPath)){
                var dispatch=new NavigationDispatch(journal,new NavigationFeedbackMailbox(java.nio.file.Path.of(args[13])),java.nio.file.Path.of(args[11]));
                String craftDb=System.getProperty("vitia.craft.journal","");
                String craftDir=System.getProperty("vitia.craft.feedback.directory","");
                if(craftDb.isBlank()&&craftDir.isBlank())watch(snapshot,state,intent,routes,dispatch,null);
                else {
                    if(craftDb.isBlank()||craftDir.isBlank())throw new IllegalArgumentException("both craft paths required");
                    var cp=java.nio.file.Path.of(craftDb);
                    if(java.util.stream.Stream.of(statePath,routePath,journalPath,cp).map(p->p.toAbsolutePath().normalize()).distinct().count()!=4)throw new IllegalArgumentException("separate craft database required");
                    try(var cj=new CraftJournal(cp)){
                        watch(snapshot,state,intent,routes,dispatch,new CraftDispatch(cj,new CraftFeedbackMailbox(java.nio.file.Path.of(craftDir)),java.nio.file.Path.of(args[11])));
                    }
                }
            }return;
        }
        if(args.length!=0)throw new IllegalArgumentException("usage: [--watch snapshot-file]");
        var in=new BufferedInputStream(System.in);
        while(true){
            in.mark(1);if(in.read()==-1)return;in.reset();
            var snapshot=BridgeCodec.snapshot(BridgeTransport.read(in));
            var a=assess(snapshot,System.currentTimeMillis());
            System.out.println("shadow status="+a.status()+" goal="+a.goal()+" observe="+a.observe()+" steps="+a.hypotheticalSteps()+" obstacles="+ObstacleDiagnostics.describe(snapshot,System.currentTimeMillis()));
        }
    }
}

