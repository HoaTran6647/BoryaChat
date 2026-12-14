package com.example.mimichat;

import com.example.mimichat.networking.GuidePayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.registry.tag.StructureTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative task coordinator. Explicit player movement commands are
 * re-applied periodically so ordinary idle/shelter behavior is less likely to
 * cancel them. It deliberately does not disable all vanilla/mod AI goals.
 */
public final class BoryaTaskController implements ModInitializer {
    private enum State { GUIDE, FOLLOW, WORK }
    private record Session(UUID buddyId, State state, BlockPos destination, String label,
                           int ticksLeft, int warningCooldown, int stuckTicks, int refreshTicks) { }

    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, BlockPos> LAST_DESTINATIONS = new ConcurrentHashMap<>();
    private static final double BORYA_SEARCH_RANGE = 24.0;
    private static final double FOLLOW_STOP_DISTANCE = 2.8;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(GuidePayload.ID, GuidePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(GuidePayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            context.server().execute(() -> handleRequest(player, payload.targetType()));
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    private void handleRequest(ServerPlayerEntity player, String request) {
        ServerWorld world = player.getServerWorld();
        Session old = SESSIONS.get(player.getUuid());

        if ("status".equals(request)) {
            if (old == null) {
                tell(player, "Hiện tại mình chưa nhận nhiệm vụ dẫn đường hay đi theo.");
            } else if (old.state() == State.FOLLOW) {
                tell(player, "Mình đang ở chế độ đi theo chủ nhân.");
            } else {
                int distance = (int) Math.sqrt(player.getBlockPos().getSquaredDistance(old.destination()));
                tell(player, "Còn khoảng " + distance + " block tới " + old.label() + ".");
            }
            return;
        }

        if ("stop".equals(request) || "stay".equals(request)) {
            SESSIONS.remove(player.getUuid());
            MobEntity nearbyBuddy = findBuddy(world, player);
            if (nearbyBuddy != null) {
                if (nearbyBuddy.hasVehicle()) nearbyBuddy.stopRiding();
                nearbyBuddy.getNavigation().stop();
            }
            tell(player, "Được rồi, mình sẽ dừng lại và chờ chủ nhân.");
            return;
        }

        MobEntity buddy = findBuddy(world, player);
        if (buddy == null) {
            tell(player, "Mình chưa tìm thấy Borya ở gần đây.");
            return;
        }

        if ("follow".equals(request)) {
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.FOLLOW,
                    player.getBlockPos(), "chủ nhân", Integer.MAX_VALUE, 0, 0, 0));
            buddy.getNavigation().startMovingTo(player, 1.15);
            tell(player, "Mình đã chuyển sang chế độ đi theo chủ nhân.");
            return;
        }
        if ("work".equals(request)) {
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.WORK,
                    player.getBlockPos(), "công việc", 2400, 0, 0, 0));
            return;
        }

        BlockPos origin = player.getBlockPos();
        boolean findNew = request.endsWith(":new");
        String target = findNew ? request.substring(0, request.length() - 4) : request;
        BlockPos prevDest = LAST_DESTINATIONS.get(player.getUuid());

        if (findNew && prevDest != null) {
            double dx = origin.getX() - prevDest.getX();
            double dz = origin.getZ() - prevDest.getZ();
            double d = Math.hypot(dx, dz);
            if (d < 50.0) {
                double angle = world.random.nextDouble() * Math.PI * 2.0;
                origin = origin.add((int) (Math.cos(angle) * 500), 0, (int) (Math.sin(angle) * 500));
            } else {
                origin = origin.add((int) ((dx / d) * 500), 0, (int) ((dz / d) * 500));
            }
        }

        BlockPos destination = null;
        String label;
        switch (target) {
            case "village" -> {
                destination = world.locateStructure(StructureTags.VILLAGE, origin, 64, false);
                label = findNew ? "ngôi làng mới khác" : "ngôi làng gần nhất";
            }
            case "mineshaft" -> {
                destination = world.locateStructure(StructureTags.MINESHAFT, origin, 64, false);
                label = findNew ? "hầm mỏ mới khác" : "hầm mỏ bỏ hoang";
            }
            case "forest" -> {
                var found = world.locateBiome(b -> b.isIn(net.minecraft.registry.tag.BiomeTags.IS_FOREST), origin, 1600, 32, 64);
                destination = found != null ? found.getFirst() : null;
                label = findNew ? "khu rừng mới khác" : "khu rừng gần nhất";
            }
            default -> {
                destination = world.locateStructure(StructureTags.VILLAGE, origin, 40, false);
                label = "vùng đất mới";
                if (destination == null) {
                    double angle = world.random.nextDouble() * Math.PI * 2.0;
                    destination = new BlockPos(origin.getX() + (int) (Math.cos(angle) * 120),
                            origin.getY(), origin.getZ() + (int) (Math.sin(angle) * 120));
                    label = "vùng đất mới phía xa";
                }
            }
        }

        if (findNew && prevDest != null && destination != null && destination.getSquaredDistance(prevDest) < 10000) {
            origin = origin.add(600, 0, 600);
            if ("village".equals(target)) {
                destination = world.locateStructure(StructureTags.VILLAGE, origin, 80, false);
            } else if ("mineshaft".equals(target)) {
                destination = world.locateStructure(StructureTags.MINESHAFT, origin, 80, false);
            } else if ("forest".equals(target)) {
                var found = world.locateBiome(b -> b.isIn(net.minecraft.registry.tag.BiomeTags.IS_FOREST), origin, 2000, 32, 64);
                if (found != null) destination = found.getFirst();
            }
        }

        if (destination == null) {
            tell(player, "Khu vực quanh đây rộng quá, mình chưa tìm thấy địa điểm phù hợp.");
            return;
        }
        SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.GUIDE,
                destination, label, 3600, 0, 0, 0));
                LAST_DESTINATIONS.put(player.getUuid(), destination);
        int distance = (int) Math.sqrt(origin.getSquaredDistance(destination));
        tell(player, "Mình tìm thấy " + label + ", cách khoảng " + distance + " block. Đi theo mình nào!");
    }

    private void tick(MinecraftServer server) {
        if (SESSIONS.isEmpty()) return;
        for (Map.Entry<UUID, Session> entry : SESSIONS.entrySet()) {
            UUID playerId = entry.getKey();
            Session session = entry.getValue();
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(playerId);
            if (player == null || !player.isAlive() || (session.state() == State.GUIDE && session.ticksLeft() <= 0)) {
                            if (player != null) {
                Entity entity = player.getServerWorld().getEntity(session.buddyId());
                if (entity != null && entity.hasVehicle()) entity.stopRiding();
            }

                SESSIONS.remove(playerId);
                continue;
            }
            ServerWorld world = player.getServerWorld();
            Entity entity = world.getEntity(session.buddyId());
            if (!(entity instanceof MobEntity buddy) || !buddy.isAlive()) {
                SESSIONS.remove(playerId);
                continue;
            }
            suppressRainShelterGoals(buddy);

            // LOGIC THUYỀN THEO TRẠNG THÁI (FOLLOW vs GUIDE)
            if (session.state() == State.FOLLOW) {
                if (player.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity playerBoat) {
                    if (playerBoat.getFirstPassenger() == player) {
                        if (buddy.getVehicle() != playerBoat && playerBoat.getPassengerList().size() < 2 && buddy.squaredDistanceTo(playerBoat) <= 64.0) {
                            buddy.startRiding(playerBoat, true);
                        }
                    }
                    if (buddy.getVehicle() == playerBoat) {
                        continue;
                    }
                } else {
                    if (buddy.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity) {
                        buddy.stopRiding();
                    }
                }
            } else if (session.state() == State.GUIDE) {
                double arriveDist = Math.sqrt(buddy.squaredDistanceTo(
                        session.destination().getX(), buddy.getY(), session.destination().getZ()));
                if (arriveDist <= 14.0) {
                    if (buddy.hasVehicle()) buddy.stopRiding();
                    if (player.hasVehicle()) player.stopRiding();
                    buddy.getNavigation().stop();
                    tell(player, "Tới nơi rồi! Đây chính là " + session.label() + " nè!");
                    SESSIONS.remove(playerId);
                    continue;
                }

                net.minecraft.entity.vehicle.BoatEntity boat = null;
                if (player.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity pb) {
                    boat = pb;
                } else if (buddy.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity bb) {
                    boat = bb;
                } else {
                    var nearBoats = world.getEntitiesByClass(net.minecraft.entity.vehicle.BoatEntity.class,
                            buddy.getBoundingBox().expand(5.0), Entity::isAlive);
                    if (!nearBoats.isEmpty()) {
                        boat = nearBoats.get(0);
                    }
                }

                if (boat != null) {
                    // Đảm bảo Borya luôn là hành khách đầu tiên (firstPassenger - ghế lái phía trước)
                    // và người chơi ngồi ghế sau (nếu người chơi lên trước thì tự động sắp xếp lại)
                    if (boat.getFirstPassenger() != buddy) {
                        boolean playerWasRiding = boat.getPassengerList().contains(player);
                        if (buddy.getVehicle() == boat) buddy.stopRiding();
                        if (playerWasRiding) player.stopRiding();
                        buddy.startRiding(boat, true);
                        if (playerWasRiding) {
                            player.startRiding(boat, true);
                        }
                    }
                    if (!boat.getPassengerList().contains(player) && player.squaredDistanceTo(boat) <= 25.0 && boat.getPassengerList().size() < 2) {
                        player.startRiding(boat, true);
                    }

                    if (buddy.getVehicle() == boat && boat.getFirstPassenger() == buddy) {
                        double dx = session.destination().getX() - boat.getX();
                        double dz = session.destination().getZ() - boat.getZ();
                        double dist = Math.hypot(dx, dz);
                        if (dist > 6.0) {
                            float targetYaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
                            // Né chướng ngại vật phía trước mũi thuyền (đảo, bờ đất, đá)
                            double rad = Math.toRadians(targetYaw + 90.0f);
                            BlockPos frontPos = BlockPos.ofFloored(boat.getX() + Math.cos(rad) * 3.0, boat.getY() + 0.4, boat.getZ() + Math.sin(rad) * 3.0);
                            if (!world.getBlockState(frontPos).isAir() && !world.getFluidState(frontPos).isIn(FluidTags.WATER)) {
                                targetYaw += 55.0f;
                                rad = Math.toRadians(targetYaw + 90.0f);
                            }
                            boat.setYaw(targetYaw);
                            buddy.setYaw(targetYaw);
                            boolean hasPlayer = boat.getPassengerList().contains(player);
                            double speed = hasPlayer ? 0.42 : 0.08;
                            boat.setVelocity(Math.cos(rad) * speed, boat.getVelocity().y, Math.sin(rad) * speed);
                            boat.velocityModified = true;
                        }
                        continue;
                    }
                } else if (buddy.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity) {
                    buddy.stopRiding();
                }
            } else if (buddy.getVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity) {
                buddy.stopRiding();
            }

            if (session.state() == State.WORK) {
                if (session.ticksLeft() <= 1) {
                    SESSIONS.remove(playerId);
                } else {
                    SESSIONS.put(playerId, new Session(session.buddyId(), State.WORK,
                            session.destination(), session.label(), session.ticksLeft() - 1, 0, 0, 0));
                }
                continue;
            }

            if (session.state() == State.FOLLOW) {
                double distanceSquared = buddy.squaredDistanceTo(player);
                if (distanceSquared > FOLLOW_STOP_DISTANCE * FOLLOW_STOP_DISTANCE) {
                    double speed = distanceSquared > 10.0 * 10.0 ? 1.35 : 1.2;
                    buddy.getNavigation().startMovingTo(player, speed);
                } else {
                    buddy.getNavigation().stop();
                    buddy.getLookControl().lookAt(player, 30.0f, 30.0f);
                }
                SESSIONS.put(playerId, new Session(session.buddyId(), State.FOLLOW,
                        player.getBlockPos(), "chủ nhân", Integer.MAX_VALUE, 0, 0, 0));
                continue;
            }

            int warningCooldown = Math.max(0, session.warningCooldown() - 1);
            int stuck = session.stuckTicks();
            int refresh = Math.max(0, session.refreshTicks() - 1);

            if (warningCooldown == 0 && session.ticksLeft() % 40 == 0) {
                boolean hostileNearby = !world.getEntitiesByClass(HostileEntity.class,
                        buddy.getBoundingBox().expand(8.0), Entity::isAlive).isEmpty();
                if (hostileNearby) {
                    tell(player, "Cẩn thận! Có quái vật ở gần đây.");
                    warningCooldown = 240;
                }
            }

            if (buddy.squaredDistanceTo(player) > 22.0 * 22.0) {
                buddy.getNavigation().stop();
                buddy.getLookControl().lookAt(player, 30.0f, 30.0f);
            } else {
                double dx = session.destination().getX() - buddy.getX();
                double dz = session.destination().getZ() - buddy.getZ();
                double length = Math.max(1.0, Math.hypot(dx, dz));
                double stepX = buddy.getX() + (dx / length) * Math.min(18.0, length);
                double stepZ = buddy.getZ() + (dz / length) * Math.min(18.0, length);
                BlockPos ahead = BlockPos.ofFloored(buddy.getX() + (dx / length) * 2.5,
                        buddy.getY() - 0.5, buddy.getZ() + (dz / length) * 2.5);
                boolean waterAhead = buddy.isTouchingWater() || world.getFluidState(ahead).isIn(FluidTags.WATER);
                if (waterAhead) {
                    buddy.getNavigation().stop();
                    if (warningCooldown == 0) {
                        tell(player, "Phía trước có nước. Mình chờ chủ nhân tìm lối qua an toàn nhé!");
                        warningCooldown = 300;
                    }
                } else {
                    // Luôn giữ lệnh dẫn đường liên tục để chặn AI đi lang thang xen vào
                    if (refresh <= 0 || buddy.getNavigation().isIdle()) {
                        buddy.getNavigation().startMovingTo(stepX, buddy.getY(), stepZ, 1.25);
                        refresh = 12;
                    }
                    // Chỉ tính bị kẹt khi thực thể thật sự đứng yên tại chỗ (vận tốc ngang gần bằng 0) liên tục ít nhất 45 ticks
                    if (buddy.getVelocity().horizontalLengthSquared() < 0.0004) {
                        stuck++;
                        if (stuck >= 45 && warningCooldown == 0) {
                            tell(player, "Đường phía trước hơi khó đi. Mình đang tìm lối vòng nhé!");
                            warningCooldown = 300;
                            stuck = 0;
                        }
                    } else {
                        stuck = 0;
                    }
                }
            }

            SESSIONS.put(playerId, new Session(session.buddyId(), State.GUIDE,
                    session.destination(), session.label(), session.ticksLeft() - 1,
                    warningCooldown, stuck, refresh));
        }
        }
    

    /** Used by the shelter mixin to let an explicit player task outrank idle rain sheltering. */
    public static boolean hasPriorityTask(Object entity) {
        if (!(entity instanceof Entity target)) return false;
        UUID id = target.getUuid();
        return SESSIONS.values().stream().anyMatch(session -> session.buddyId().equals(id)
                && (session.state() == State.FOLLOW || session.state() == State.GUIDE || session.state() == State.WORK));
    }

    private static MobEntity findBuddy(ServerWorld world, ServerPlayerEntity player) {
        return world.getEntitiesByClass(MobEntity.class, player.getBoundingBox().expand(BORYA_SEARCH_RANGE),
                mob -> mob.isAlive() && isBorya(mob)).stream().findFirst().orElse(null);
    }

    private static boolean isBorya(Entity entity) {
        for (Class<?> type = entity.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getSimpleName().equals("BoryaEntity")) return true;
        }
        return false;
    }

    private static void tell(ServerPlayerEntity player, String message) {
        player.sendMessage(Text.literal("§d[Borya] §f" + message), false);
    }

     public static void suppressRainShelterGoals(net.minecraft.entity.mob.MobEntity buddy) {
        if (buddy == null || !hasPriorityTask(buddy)) return;
        try {
            Object selector = null;
            for (java.lang.reflect.Field f : net.minecraft.entity.mob.MobEntity.class.getDeclaredFields()) {
                if (f.getType() == net.minecraft.entity.ai.goal.GoalSelector.class) {
                    f.setAccessible(true);
                    selector = f.get(buddy);
                    break;
                }
            }
            if (selector == null) return;
            for (java.lang.reflect.Field f : net.minecraft.entity.ai.goal.GoalSelector.class.getDeclaredFields()) {
                if (java.util.Set.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    java.util.Set<?> goals = (java.util.Set<?>) f.get(selector);
                    java.util.Iterator<?> it = goals.iterator();
                    while (it.hasNext()) {
                        Object pg = it.next();
                        for (java.lang.reflect.Field gf : pg.getClass().getDeclaredFields()) {
                            if (net.minecraft.entity.ai.goal.Goal.class.isAssignableFrom(gf.getType())) {
                                gf.setAccessible(true);
                                Object g = gf.get(pg);
                                if (g != null && g.getClass().getName().toLowerCase(java.util.Locale.ROOT).contains("shelter")) {
                                    ((net.minecraft.entity.ai.goal.Goal) g).stop();
                                    it.remove();
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
