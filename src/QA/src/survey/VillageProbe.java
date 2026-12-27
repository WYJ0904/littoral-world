package survey;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import static net.minecraft.world.entity.ai.memory.MemoryModuleType.*;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;

/** Integrated server thread only. No mutation except the explicit trade subcommand. */
public final class VillageProbe {
    private static void log(String s) { System.out.println("[VillageQA] " + s); }
    public static void run(ServerPlayer player, String[] a) {
        try {
            if (a.length >= 2 && a[1].equals("trade") && a.length <= 3) {
                trade(player, a.length == 3 ? Integer.valueOf(a[2]) : null);
                return;
            }
            int radius = a.length == 1 ? 48 : Integer.parseInt(a[1]);
            if (a.length > 2 || radius < 1 || radius > 128) throw new NumberFormatException();
            survey(player, radius);
        } catch (NumberFormatException ex) {
            log("usage: villages [1..128] | villages trade [villagerId]");
        }
    }

    private static boolean inside(BlockPos p, BlockPos center, int r) {
        return Math.abs(p.getX()-center.getX()) <= r && Math.abs(p.getZ()-center.getZ()) <= r;
    }

    private static String items(Container c) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < c.getContainerSize(); i++)
            if (!c.getItem(i).isEmpty()) result.add(i+"="+c.getItem(i));
        return result.toString();
    }

    private static <T> Optional<T> memory(Villager v, MemoryModuleType<T> type) {
        var value = v.getBrain().getMemoryInternal(type);
        return value == null ? Optional.empty() : value;
    }

    private static boolean eligible(Villager v) {
        var job = v.getVillagerData().profession();
        return v.isAlive() && !v.isBaby() && !v.isSleeping() && !v.isTrading()
            && !job.is(VillagerProfession.NONE) && !job.is(VillagerProfession.NITWIT);
    }

    private static void describe(Villager v) {
        var brain = v.getBrain();
        var path = v.getNavigation().getPath();
        log("villager id="+v.getId()+" uuid="+v.getUUID()+" pos="+v.position()
            +" age="+v.getAge()+" job="+v.getVillagerData().profession().getRegisteredName()
            +" level="+v.getVillagerData().level()+" xp="+v.getVillagerXp()+" eligible="+eligible(v)
            +" home="+memory(v,HOME).orElse(null)+" site="+memory(v,JOB_SITE).orElse(null)
            +" seeking="+memory(v,POTENTIAL_JOB_SITE).orElse(null)+" meeting="+memory(v,MEETING_POINT).orElse(null)
            +" activity="+brain.getActiveActivities()+" running="+brain.getRunningBehaviors().stream().map(b->b.debugString()).toList()
            +" workedAt="+memory(v,LAST_WORKED_AT_POI).orElse(null)+" sleptAt="+memory(v,LAST_SLEPT).orElse(null)
            +" wokeAt="+memory(v,LAST_WOKEN).orElse(null)+" sleeping="+v.isSleeping()+" bed="+v.getSleepingPos().orElse(null)
            +" walk="+memory(v,WALK_TARGET).map(t->t.getTarget().currentBlockPosition()).orElse(null)
            +" path="+(path==null ? "none" : path.getTarget()+" reachable="+path.canReach()+" progress="+path.getNextNodeIndex()+"/"+path.getNodeCount()+" done="+path.isDone())
            +" stuckSince="+memory(v,CANT_REACH_WALK_TARGET_SINCE).orElse(null)
            +" canBreed="+v.canBreed()+" mate="+memory(v,BREED_TARGET).map(m->m.getId()).orElse(null)
            +" wantsFood="+v.wantsMoreFood()+" seeds="+v.hasFarmSeeds()+" inventory="+items(v.getInventory()));
    }

    private static void survey(ServerPlayer p, int r) {
        var w = p.level();
        var center = p.blockPosition();
        int x = center.getX(), z = center.getZ();
        log("begin dimension="+w.dimension()+" tick="+w.getGameTime()+" dayTime="+Math.floorMod(w.getOverworldClockTime(),24000)
            +" center="+center+" squareRadius="+r+" player="+p.getId());
        var box = new AABB(x-r,w.getMinY(),z-r,x+r+1,w.getMaxY()+1,z+r+1);
        Map<String,Integer> mobs = new TreeMap<>(), crops = new TreeMap<>(), poi = new TreeMap<>();
        int ready=0, sleeping=0, heads=0, occupied=0, free=0, loaded=0, missing=0, farmland=0, lootTables=0;
        for (var mob : w.getEntitiesOfClass(Mob.class,box,m->m.isAlive() && inside(m.blockPosition(),center,r))) {
            mobs.merge(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString(),1,Integer::sum);
            if (mob instanceof Villager v) {
                describe(v);
                if (v.canBreed()) ready++;
                if (v.isSleeping()) sleeping++;
            }
        }
        for (int cx=(x-r)>>4;cx<=(x+r)>>4;cx++) for (int cz=(z-r)>>4;cz<=(z+r)>>4;cz++) {
            var chunk = w.getChunkSource().getChunkNow(cx,cz);
            if (chunk==null) { missing++; continue; }
            loaded++;
            for (var entry : w.getPoiManager().getInChunk(t->true,chunk.getPos(),PoiManager.Occupancy.ANY).toList()) {
                var pos = entry.getPos();
                if (!inside(pos,center,r)) continue;
                var type = entry.getPoiType();
                poi.merge(type.getRegisteredName(),1,Integer::sum);
                if (type.equals(PoiTypes.HOME) && entry.hasSpace()) free++;
                log("poi="+type.getRegisteredName()+" pos="+pos+" free="+entry.getFreeTickets()+"/"+type.value().maxTickets()
                    +" state="+chunk.getBlockState(pos));
            }
            for (var be : chunk.getBlockEntities().values()) {
                if (!inside(be.getBlockPos(),center,r) || !(be instanceof RandomizableContainerBlockEntity c)) continue;
                var table = c.getLootTable();
                if (table!=null) lootTables++;
                log("container pos="+c.getBlockPos()+" block="+c.getBlockState()+" table="+table
                    +(table==null ? " contents="+items(c) : " unopened"));
            }
            for (int i=0;i<chunk.getSections().length;i++) {
                var section = chunk.getSections()[i];
                if (!section.maybeHas(s->s.getBlock() instanceof CropBlock || s.getBlock() instanceof BedBlock || s.is(Blocks.FARMLAND))) continue;
                for (int dx=0;dx<16;dx++) for (int dz=0;dz<16;dz++) {
                    int bx=cx*16+dx, bz=cz*16+dz;
                    if (Math.abs(bx-x)>r || Math.abs(bz-z)>r) continue;
                    for (int dy=0;dy<16;dy++) {
                        var s=section.getBlockState(dx,dy,dz);
                        if (s.is(Blocks.FARMLAND)) farmland++;
                        if (s.getBlock() instanceof CropBlock crop) {
                            String label=BuiltInRegistries.BLOCK.getKey(crop)+"@"+crop.getAge(s);
                            crops.merge(label,1,Integer::sum);
                            // Small snapshots can distinguish growth from replanting at the same position.
                            if (r<=16) log("crop="+label+" pos="+new BlockPos(bx,chunk.getSectionYFromSectionIndex(i)*16+dy,bz));
                        }
                        if (s.getBlock() instanceof BedBlock && s.getValue(BedBlock.PART)==BedPart.HEAD) {
                            heads++;
                            if (s.getValue(BedBlock.OCCUPIED)) occupied++;
                        }
                    }
                }
            }
        }
        log("end tick="+w.getGameTime()+" chunks="+loaded+" missing="+missing+" mobs="+mobs+" POIs="+poi
            +" bedHeads="+heads+" occupiedHeads="+occupied+" freeHomePOIs="+free+" sleepingVillagers="+sleeping
            +" breedReady="+ready+" farmland="+farmland+" cropsByAge="+crops+" unopenedLootTables="+lootTables);
    }

    private static int count(ServerPlayer p, ItemStack sample) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s->ItemStack.isSameItemSameComponents(s,sample))
            .mapToInt(ItemStack::getCount).sum();
    }

    private static void trade(ServerPlayer p, Integer id) {
        var inv = p.getInventory();
        if (p.isSpectator() || !p.isAlive() || !p.getMainHandItem().isEmpty() || p.containerMenu!=p.inventoryMenu
                || !p.inventoryMenu.getCarried().isEmpty() || inv.getFreeSlot()<0) {
            log("trade skipped: need live non-spectator, empty main hand, free slot and closed menu"); return;
        }
        var v = p.level().getEntitiesOfClass(Villager.class,p.getBoundingBox().inflate(8),m->
            (id==null || id==m.getId()) && eligible(m) && p.isWithinEntityInteractionRange(m,0) && p.hasLineOfSight(m))
            .stream().min(Comparator.comparingDouble(m->p.distanceToSqr(m))).orElse(null);
        if (v==null) { log("trade skipped: no eligible visible villager in reach id="+id); return; }
        try {
            var response = p.interactOn(v,InteractionHand.MAIN_HAND,v.getBoundingBox().getCenter().subtract(v.position()));
            log("interact id="+v.getId()+" uuid="+v.getUUID()+" player="+p.getId()+" response="+response+" menu="+p.containerMenu.getClass().getSimpleName());
            if (!(p.containerMenu instanceof MerchantMenu menu) || v.getTradingPlayer()!=p || !menu.stillValid(p)) {
                log("trade skipped: native merchant menu unavailable"); return;
            }
            for (int i=0;i<menu.getOffers().size();i++) {
                var offer = menu.getOffers().get(i);
                var cost=offer.getCostA().copy();
                var result=offer.getResult().copy();
                if (offer.isOutOfStock() || !offer.getCostB().isEmpty() || cost.isEmpty() || result.isEmpty()
                        || !offer.satisfiedBy(cost,ItemStack.EMPTY) || ItemStack.isSameItemSameComponents(cost,result)) continue;
                int slot=inv.getFreeSlot();
                var source=menu.findSlot(inv,slot);
                if (slot<0 || source.isEmpty() || !inv.getItem(slot).isEmpty()) break;
                int uses=offer.getUses(), xp=v.getVillagerXp(), before=count(p,cost), owned=count(p,result);
                log("trade before offer="+i+" cost="+cost+" result="+result+" uses="+uses+" xp="+xp+" quotedXp="+offer.getXp()+" inventory="+items(inv));
                menu.setSelectionHint(i);
                // Seed just this quote. Manual clicks avoid auto-filling other player stacks.
                inv.setItem(slot,cost.copy());
                inv.setChanged();
                int funded=count(p,cost);
                log("trade supplied slot="+slot+" material="+inv.getItem(slot)+" total="+funded);
                if (funded!=before+cost.getCount()) { log("trade FAIL material count mismatch"); return; }
                menu.clicked(source.getAsInt(),0,ContainerInput.PICKUP,p);
                menu.clicked(0,0,ContainerInput.PICKUP,p);
                var paid=menu.getSlot(0).getItem();
                var preview=menu.getSlot(2).getItem();
                log("trade payment="+paid+" preview="+preview);
                if (!ItemStack.matches(paid,cost) || !ItemStack.matches(preview,result) || !menu.getCarried().isEmpty()) {
                    log("trade FAIL native preview mismatch; closing and returning unspent material"); return;
                }
                menu.clicked(2,0,ContainerInput.QUICK_MOVE,p);
                menu.broadcastChanges();
                boolean ok=offer.getUses()==uses+1 && v.getVillagerXp()==xp+offer.getXp()
                    && count(p,cost)==before && count(p,result)==owned+result.getCount()
                    && menu.getSlot(0).getItem().isEmpty() && menu.getSlot(1).getItem().isEmpty() && menu.getCarried().isEmpty();
                log("trade "+(ok?"PASS":"FAIL")+" id="+v.getId()+" uses="+offer.getUses()+" xp="+v.getVillagerXp()
                    +" costCount="+before+"->"+count(p,cost)+" outputCount="+owned+"->"+count(p,result)+" inventory="+items(inv));
                return;
            }
            log("trade skipped: no stocked matching single-input offer or available slot");
        } finally {
            if (p.containerMenu instanceof MerchantMenu) p.closeContainer();
            log("trade closed="+(p.containerMenu==p.inventoryMenu)+" trading="+v.isTrading()+" inventory="+items(inv));
        }
    }
}
