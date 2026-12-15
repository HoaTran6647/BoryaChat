package com.example.mimichat;

import com.example.mimichat.networking.GuidePayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.passive.TameableEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BiomeTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.registry.tag.StructureTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.Comparator;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class BoryaTaskController implements ModInitializer {
    private enum State { GUIDE, FOLLOW, WORK, GUARD, DANCE, CELEBRATE, SIT }

    private record Session(UUID buddyId, State state, BlockPos destination, String label,
                           int ticksLeft, int warningCooldown, int stuckTicks, int refreshTicks,
                           int treasureCooldown, int lowHealthCooldown, int nextMilestoneDist) { }

    private static final Map< UUID, Session > SESSIONS = new ConcurrentHashMap<>();
    private static final Map< UUID, BlockPos > LAST_DESTINATIONS = new ConcurrentHashMap<>();
    private static final Map< UUID, BlockPos > SAVED_HOMES = new ConcurrentHashMap<>();
    private static final Set< String > UNLOCKED_FEATS = ConcurrentHashMap.newKeySet();
    private static final double BORYA_SEARCH_RANGE = 28.0;
    private static final double FOLLOW_STOP_DISTANCE = 2.8;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(GuidePayload.ID, GuidePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(GuidePayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            context.server().execute(() -> handleRequest(player, payload.targetType()));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                SESSIONS.remove(handler.getPlayer().getUuid()));

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClient && player instanceof ServerPlayerEntity sp) {
                Session s = SESSIONS.get(sp.getUuid());
                if (s != null && s.state() == State.GUIDE) {
                    BoatEntity targetBoat = null;
                    if (entity instanceof BoatEntity b) targetBoat = b;
                    else if (entity.getVehicle() instanceof BoatEntity b) targetBoat = b;
                    if (targetBoat != null && targetBoat.getFirstPassenger() != null
                            && targetBoat.getFirstPassenger().getUuid().equals(s.buddyId())
                            && !(targetBoat.getPassengerList().size() > 1)) {
                        sp.startRiding(targetBoat, false);
                        return ActionResult.SUCCESS;
                    }
                }
            }
            return ActionResult.PASS;
        });

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killedEntity) -> {
            if (entity instanceof ServerPlayerEntity player) {
                if (killedEntity instanceof EnderDragonEntity) {
                    triggerGrandCelebration(player, "dragon_slain",
                            "CHÚC MỪNG CHỦ NHÂN ĐÃ PHÁ ĐẢO RỒNG ENDER! Mình tự hào về chủ nhân quá, quẩy tung trời thôi!");
                } else if (killedEntity instanceof WitherEntity) {
                    triggerGrandCelebration(player, "wither_slain",
                            "HẠ GỤC ĐƯỢC CẢ WITHER RỒI! Chủ nhân đúng là huyền thoại, ăn mừng lớn nào!");
                }
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }
    private void handleRequest(ServerPlayerEntity player, String request) {
        ServerWorld world = player.getServerWorld();
        Session old = SESSIONS.get(player.getUuid());

        if ("help".equals(request)) {
            tell(player, "Lệnh: 'tìm làng/hầm mỏ/rừng', 'dừng dẫn đường', 'đi theo tôi', 'bảo vệ tôi', 'nhớ nhà ở đây', 'dẫn về nhà', 'đang ở đâu', 'nhảy', 'ăn mừng', 'ngồi', 'đứng im'.");
            return;
        }
        if ("status".equals(request) || "where".equals(request)) {
            MobEntity b = findBuddy(world, player);
            if (b == null) { tell(player, "Hiện chưa thấy Borya ở quanh đây."); return; }
            int dist = (int) Math.sqrt(player.squaredDistanceTo(b));
            String taskInfo = old == null ? "Tự do" : switch (old.state()) {
                case FOLLOW -> "Đi theo chủ nhân";
                case GUARD -> "Hộ vệ chiến đấu";
                case WORK -> "Làm việc";
                case DANCE -> "Đang nhảy múa";
                case CELEBRATE -> "Đang ăn mừng";
                case SIT -> "Đang ngồi nghỉ";
                case GUIDE -> "Dẫn đường tới " + old.label() + " (X=" + old.destination().getX() + ", Z=" + old.destination().getZ() + ")";
            };
            tell(player, String.format("Vị trí: X=%d, Y=%d, Z=%d (cách %d block) | Máu: %.0f/%.0f | Nhiệm vụ: %s",
                    b.getBlockX(), b.getBlockY(), b.getBlockZ(), dist, b.getHealth(), b.getMaxHealth(), taskInfo));
            return;
        }
        if ("sethome".equals(request)) {
            BlockPos pos = player.getBlockPos();
            SAVED_HOMES.put(player.getUuid(), pos);
            tell(player, String.format("Đã ghi nhớ tọa độ căn cứ tại X=%d, Y=%d, Z=%d!", pos.getX(), pos.getY(), pos.getZ()));
            return;
        }
        if ("stop".equals(request) || "stay".equals(request) || "freeze".equals(request)) {
            SESSIONS.remove(player.getUuid());
            MobEntity nearbyBuddy = findBuddy(world, player);
            if (nearbyBuddy != null) {
                if (nearbyBuddy.hasVehicle()) nearbyBuddy.stopRiding();
                nearbyBuddy.getNavigation().stop();
                nearbyBuddy.setTarget(null);
                setSittingPose(nearbyBuddy, false);
            }
            tell(player, "freeze".equals(request) ? "Mình đang đứng im bất động đây!" : "Được rồi, mình dừng lại và chờ chủ nhân.");
            return;
        }

        MobEntity buddy = findBuddy(world, player);
        if (buddy == null) { tell(player, "Mình chưa tìm thấy Borya ở gần đây."); return; }

        if ("dance".equals(request)) {
            if (buddy.hasVehicle()) buddy.stopRiding();
            setSittingPose(buddy, false);
            buddy.getNavigation().stop();
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.DANCE,
                    buddy.getBlockPos(), "nhảy", 100, 0, 0, 0, 0, 0, 0));
            return;
        }
        if ("celebrate".equals(request)) {
            if (buddy.hasVehicle()) buddy.stopRiding();
            setSittingPose(buddy, false);
            buddy.getNavigation().stop();
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.CELEBRATE,
                    buddy.getBlockPos(), "ăn mừng", 140, 0, 0, 0, 0, 0, 0));
            return;
        }
        if ("sit".equals(request)) {
            if (buddy.hasVehicle()) buddy.stopRiding();
            buddy.getNavigation().stop();
            setSittingPose(buddy, true);
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.SIT,
                    buddy.getBlockPos(), "ngồi", Integer.MAX_VALUE, 0, 0, 0, 0, 0, 0));
            return;
        }

        setSittingPose(buddy, false);
        if ("follow".equals(request)) {
            buddy.setTarget(null);
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.FOLLOW,
                    player.getBlockPos(), "chủ nhân", Integer.MAX_VALUE, 0, 0, 0, 0, 0, 0));
            buddy.getNavigation().startMovingTo(player, 1.2);
            tell(player, "Mình đã chuyển sang chế độ đi theo chủ nhân.");
            return;
        }
        if ("guard".equals(request)) {
            if (buddy.hasVehicle()) buddy.stopRiding();
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.GUARD,
                    player.getBlockPos(), "hộ vệ", Integer.MAX_VALUE, 0, 0, 0, 0, 0, 0));
            tell(player, "Chế độ hộ vệ bật! Mình sẽ dọn sạch quái vật quanh chủ nhân.");
            return;
        }
        if ("work".equals(request)) {
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.WORK,
                    player.getBlockPos(), "công việc", 2400, 0, 0, 0, 0, 0, 0));
            return;
        }
        if ("home".equals(request)) {
            BlockPos home = SAVED_HOMES.get(player.getUuid());
            if (home == null) {
                tell(player, "Chủ nhân chưa lưu tọa độ nhà! Hãy đứng ở nhà và nói 'Borya nhớ nhà ở đây' trước nhé.");
                return;
            }
            int distance = (int) Math.sqrt(player.getBlockPos().getSquaredDistance(home));
            int firstMilestone = Math.max(0, ((distance - 1) / 100) * 100);
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.GUIDE,
                    home, "căn cứ đã lưu", 6000, 0, 0, 0, 0, 0, firstMilestone));
            tell(player, String.format("Đang dẫn về căn cứ tại X=%d, Z=%d (cách %d block)!", home.getX(), home.getZ(), distance));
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
                var found = world.locateBiome(b -> b.isIn(BiomeTags.IS_FOREST), origin, 1600, 32, 64);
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

        if (findNew && prevDest != null && destination != null && !(destination.getSquaredDistance(prevDest) >= 10000)) {
            origin = origin.add(600, 0, 600);
            if ("village".equals(target)) destination = world.locateStructure(StructureTags.VILLAGE, origin, 80, false);
            else if ("mineshaft".equals(target)) destination = world.locateStructure(StructureTags.MINESHAFT, origin, 80, false);
            else if ("forest".equals(target)) {
                var found = world.locateBiome(b -> b.isIn(BiomeTags.IS_FOREST), origin, 2000, 32, 64);
                if (found != null) destination = found.getFirst();
            }
        }

        if (destination == null) {
            tell(player, "Khu vực quanh đây rộng quá, mình chưa tìm thấy địa điểm phù hợp.");
            return;
        }
        int distance = (int) Math.sqrt(player.getBlockPos().getSquaredDistance(destination));
        int firstMilestone = Math.max(0, ((distance - 1) / 100) * 100);
        SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.GUIDE,
                destination, label, 6000, 0, 0, 0, 0, 0, firstMilestone));
        LAST_DESTINATIONS.put(player.getUuid(), destination);
        tell(player, String.format("Mình tìm thấy %s tại tọa độ X=%d, Z=%d (cách %d block). Đi theo mình nào!",
                label, destination.getX(), destination.getZ(), distance));
    }
    private void tick(MinecraftServer server) {
        if (server.getTicks() % 20 == 0) {
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                checkPlayerAchievements(p);
            }
        }
        if (SESSIONS.isEmpty()) return;
        for (Map.Entry< UUID, Session > entry : SESSIONS.entrySet()) {
            UUID playerId = entry.getKey();
            Session session = entry.getValue();
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(playerId);
            if (player == null || !player.isAlive() || (session.state() == State.GUIDE && !(session.ticksLeft() > 0))) {
                if (player != null) {
                    Entity e = player.getServerWorld().getEntity(session.buddyId());
                    if (e != null && e.hasVehicle()) e.stopRiding();
                }
                SESSIONS.remove(playerId);
                continue;
            }
            ServerWorld world = player.getServerWorld();
            Entity entity = world.getEntity(session.buddyId());
            if (!(entity instanceof MobEntity buddy) || !buddy.isAlive() || buddy.getWorld() != world) {
                SESSIONS.remove(playerId);
                continue;
            }
            suppressRainShelterGoals(buddy);

            int warningCooldown = Math.max(0, session.warningCooldown() - 1);
            int stuck = session.stuckTicks();
            int refresh = Math.max(0, session.refreshTicks() - 1);
            int treasureCooldown = Math.max(0, session.treasureCooldown() - 1);
            int lowHealthCooldown = Math.max(0, session.lowHealthCooldown() - 1);

            if (session.state() == State.DANCE || session.state() == State.CELEBRATE) {
                buddy.getNavigation().stop();
                buddy.setYaw(buddy.getYaw() + (session.state() == State.CELEBRATE ? 28.0f : 18.0f));
                buddy.setHeadYaw(buddy.getYaw());
                if (buddy.isOnGround()) {
                    buddy.jump();
                }
                if (session.state() == State.CELEBRATE && session.ticksLeft() % 8 == 0) {
                    world.spawnParticles(ParticleTypes.FIREWORK, buddy.getX(), buddy.getY() + 1.4, buddy.getZ(), 6, 0.4, 0.4, 0.4, 0.08);
                    world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, buddy.getX(), buddy.getY() + 1.0, buddy.getZ(), 5, 0.5, 0.5, 0.5, 0.05);
                } else if (session.ticksLeft() % 10 == 0) {
                    world.spawnParticles(ParticleTypes.NOTE, buddy.getX(), buddy.getY() + 1.5, buddy.getZ(), 2, 0.3, 0.2, 0.3, 0.1);
                }
                if (!(session.ticksLeft() > 1)) {
                    SESSIONS.remove(playerId);
                } else {
                    SESSIONS.put(playerId, new Session(session.buddyId(), session.state(),
                            session.destination(), session.label(), session.ticksLeft() - 1,
                            warningCooldown, 0, 0, treasureCooldown, lowHealthCooldown, 0));
                }
                continue;
            }

            if (session.state() == State.SIT) {
                buddy.getNavigation().stop();
                setSittingPose(buddy, true);
                buddy.getLookControl().lookAt(player, 30.0f, 30.0f);
                continue;
            }

            if (lowHealthCooldown == 0 && !(buddy.getHealth() >= buddy.getMaxHealth() * 0.35f)) {
                tell(player, "Máu mình đang thấp quá, chủ nhân cho mình xin ít thức ăn nhé!");
                lowHealthCooldown = 600;
            }
            if (treasureCooldown == 0 && !(buddy.getBlockY() >= 50) && session.ticksLeft() % 100 == 0) {
                String foundTreasure = scanNearbyTreasure(world, buddy.getBlockPos());
                if (foundTreasure != null) {
                    tell(player, "Mình cảm nhận thấy có " + foundTreasure + " ở ngay quanh đây!");
                    treasureCooldown = 1200;
                }
            }
            if (session.state() == State.WORK) {
                if (!(session.ticksLeft() > 1)) SESSIONS.remove(playerId);
                else SESSIONS.put(playerId, new Session(session.buddyId(), State.WORK,
                        session.destination(), session.label(), session.ticksLeft() - 1,
                        warningCooldown, 0, 0, treasureCooldown, lowHealthCooldown, 0));
                continue;
            }
            if (session.state() == State.GUARD) {
                HostileEntity target = (player.getAttacker() instanceof HostileEntity attacker && attacker.isAlive())
                        ? attacker
                        : world.getEntitiesByClass(HostileEntity.class, player.getBoundingBox().expand(12.0), Entity::isAlive)
                                .stream().min(Comparator.comparingDouble(buddy::squaredDistanceTo)).orElse(null);
                if (target != null) {
                    buddy.setTarget(target);
                    buddy.getNavigation().startMovingTo(target, 1.35);
                } else {
                    buddy.setTarget(null);
                    if (buddy.squaredDistanceTo(player) > 9.0) buddy.getNavigation().startMovingTo(player, 1.2);
                }
                SESSIONS.put(playerId, new Session(session.buddyId(), State.GUARD,
                        player.getBlockPos(), "hộ vệ", Integer.MAX_VALUE,
                        warningCooldown, 0, 0, treasureCooldown, lowHealthCooldown, 0));
                continue;
            }
            if (session.state() == State.FOLLOW) {
                if (player.getVehicle() instanceof BoatEntity playerBoat) {
                    if (playerBoat.getFirstPassenger() == player && buddy.getVehicle() != playerBoat
                            && !(playerBoat.getPassengerList().size() > 1) && !(buddy.squaredDistanceTo(playerBoat) > 64.0)) {
                        buddy.startRiding(playerBoat, true);
                    }
                } else {
                    if (buddy.getVehicle() instanceof BoatEntity) buddy.stopRiding();
                    double distSq = buddy.squaredDistanceTo(player);
                    if (distSq > 28.0 * 28.0 && player.isOnGround() && !player.isInLava()) {
                        buddy.teleport(world, player.getX() - 1.5, player.getY(), player.getZ() - 1.5,
                                Set.of(), buddy.getYaw(), buddy.getPitch());
                    } else if (distSq > FOLLOW_STOP_DISTANCE * FOLLOW_STOP_DISTANCE) {
                        buddy.getNavigation().startMovingTo(player, distSq > 100.0 ? 1.35 : 1.2);
                    } else {
                        buddy.getNavigation().stop();
                        buddy.getLookControl().lookAt(player, 30.0f, 30.0f);
                    }
                }
                SESSIONS.put(playerId, new Session(session.buddyId(), State.FOLLOW,
                        player.getBlockPos(), "chủ nhân", Integer.MAX_VALUE,
                        warningCooldown, 0, 0, treasureCooldown, lowHealthCooldown, 0));
                continue;
            }
            double arriveDist = Math.sqrt(buddy.squaredDistanceTo(
                    session.destination().getX(), buddy.getY(), session.destination().getZ()));
            int currentDist = (int) Math.round(arriveDist);
            int milestone = session.nextMilestoneDist();

            if (!(arriveDist > 14.0)) {
                if (buddy.hasVehicle()) buddy.stopRiding();
                if (player.hasVehicle()) player.stopRiding();
                buddy.getNavigation().stop();
                tell(player, "Tới nơi rồi! Đây chính là " + session.label() + " nè!");
                SESSIONS.remove(playerId);
                continue;
            }

            if (milestone > 0 && !(currentDist > milestone)) {
                tell(player, String.format("Tiến độ: Còn khoảng %d block nữa là tới %s (tọa độ X=%d, Z=%d)!",
                        currentDist, session.label(), session.destination().getX(), session.destination().getZ()));
                milestone = Math.max(0, milestone - 100);
            }

            if (player.getVehicle() instanceof BoatEntity boat) {
                if (boat.getFirstPassenger() == player && buddy.getVehicle() != boat
                        && !(boat.getPassengerList().size() > 1) && !(buddy.squaredDistanceTo(boat) > 64.0)) {
                    buddy.startRiding(boat, true);
                }
                double dx = session.destination().getX() - boat.getX();
                double dz = session.destination().getZ() - boat.getZ();
                int dist = (int) Math.hypot(dx, dz);
                double targetAngle = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
                double diff = ((targetAngle - player.getYaw()) % 360.0 + 540.0) % 360.0 - 180.0;
                String dirText = !(Math.abs(diff) > 20.0) ? "Đi thẳng trước mặt"
                        : (diff > 20.0 && !(diff > 150.0) ? "Quay sang PHẢI"
                        : (!(diff >= -20.0) && diff >= -150.0 ? "Quay sang TRÁI" : "Quay đầu lại"));
                player.sendMessage(Text.literal("§e[Hoa tiêu Borya] §f" + dirText + " §7(" + session.label() + " - còn " + dist + "m)"), true);
                SESSIONS.put(playerId, new Session(session.buddyId(), State.GUIDE,
                        session.destination(), session.label(), session.ticksLeft() - 1,
                        warningCooldown, 0, 0, treasureCooldown, lowHealthCooldown, milestone));
                continue;
            } else if (buddy.getVehicle() instanceof BoatEntity) {
                buddy.stopRiding();
            }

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
            } else if (buddy.isSubmergedInWater()) {
                if (warningCooldown == 0) {
                    tell(player, "Nước ở đây sâu quá, chủ nhân đặt thuyền lên rồi mình ngồi ghế sau chỉ hướng nhé!");
                    warningCooldown = 300;
                }
            } else {
                double dx = session.destination().getX() - buddy.getX();
                double dz = session.destination().getZ() - buddy.getZ();
                double length = Math.max(1.0, Math.hypot(dx, dz));
                double dirX = dx / length;
                double dirZ = dz / length;

                if (!(buddy.getVelocity().horizontalLengthSquared() >= 0.0002)) stuck++;
                else stuck = 0;

                if (stuck >= 60) {
                    double angle = Math.atan2(dirZ, dirX) + (world.random.nextBoolean() ? Math.toRadians(65) : -Math.toRadians(65));
                    dirX = Math.cos(angle);
                    dirZ = Math.sin(angle);
                    if (warningCooldown == 0) {
                        tell(player, "Đường hơi dốc, mình đang vòng qua hướng bên cạnh nhé!");
                        warningCooldown = 300;
                    }
                    stuck = 20;
                }

                double stepX = buddy.getX() + dirX * Math.min(18.0, length);
                double stepZ = buddy.getZ() + dirZ * Math.min(18.0, length);
                double stepY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, (int) Math.floor(stepX), (int) Math.floor(stepZ));
                if (Math.abs(stepY - buddy.getY()) > 16.0) stepY = buddy.getY();

                if (!(refresh > 0) || buddy.getNavigation().isIdle()) {
                    buddy.getNavigation().startMovingTo(stepX, stepY, stepZ, 1.25);
                    refresh = 12;
                }
            }

            SESSIONS.put(playerId, new Session(session.buddyId(), State.GUIDE,
                    session.destination(), session.label(), session.ticksLeft() - 1,
                    warningCooldown, stuck, refresh, treasureCooldown, lowHealthCooldown, milestone));
        }
    }

    private static void checkPlayerAchievements(ServerPlayerEntity player) {
        ServerWorld world = player.getServerWorld();
        if (world.getRegistryKey() == World.NETHER) {
            triggerGrandCelebration(player, "nether_entry",
                    "Chủ nhân đặt chân xuống Địa Ngục (Nether) rồi! Cẩn thận dung nham, quẩy mừng cột mốc mới nào!");
        } else if (world.getRegistryKey() == World.END) {
            triggerGrandCelebration(player, "end_entry",
                    "Tới vùng đất tận cùng The End rồi! Chuẩn bị hạ gục Rồng Ender thôi chủ nhân!");
        }
        if (player.getInventory().contains(Items.DIAMOND.getDefaultStack())) {
            triggerGrandCelebration(player, "first_diamond",
                    "KIM CƯƠNG KÌA! Chủ nhân giàu to rồi, để mình nhảy múa bắn pháo hoa chúc mừng nhé!");
        }
        if (player.getInventory().contains(Items.NETHERITE_INGOT.getDefaultStack())
                || player.getInventory().contains(Items.ANCIENT_DEBRIS.getDefaultStack())) {
            triggerGrandCelebration(player, "first_netherite",
                    "TRỜI ƠI NETHERITE / MẢNH VỠ CỔ ĐẠI! Đỉnh cao sinh tồn là đây chứ đâu, ăn mừng thôi!");
        }
    }

    private static void triggerGrandCelebration(ServerPlayerEntity player, String featKey, String cheerMessage) {
        String uniqueKey = player.getUuid() + ":" + featKey;
        if (!UNLOCKED_FEATS.add(uniqueKey)) return;
        MobEntity buddy = findBuddy(player.getServerWorld(), player);
        if (buddy == null) return;
        tell(player, cheerMessage);
        if (!buddy.hasVehicle()) {
            setSittingPose(buddy, false);
            buddy.getNavigation().stop();
            SESSIONS.put(player.getUuid(), new Session(buddy.getUuid(), State.CELEBRATE,
                    buddy.getBlockPos(), "ăn mừng thành tựu", 160, 0, 0, 0, 0, 0, 0));
        }
    }

    private static void setSittingPose(MobEntity buddy, boolean sitting) {
        if (buddy instanceof TameableEntity tameable) {
            tameable.setSitting(sitting);
            tameable.setInSittingPose(sitting);
        }
    }

    private static String scanNearbyTreasure(ServerWorld world, BlockPos center) {
        for (int dx = -8; !(dx > 8); dx += 2) {
            for (int dy = -5; !(dy > 5); dy += 2) {
                for (int dz = -8; !(dz > 8); dz += 2) {
                    Block block = world.getBlockState(center.add(dx, dy, dz)).getBlock();
                    if (block == Blocks.DIAMOND_ORE || block == Blocks.DEEPSLATE_DIAMOND_ORE) return "quặng Kim Cương";
                    if (block == Blocks.ANCIENT_DEBRIS) return "Mảnh Vỡ Cổ Đại";
                    if (block == Blocks.CHEST) return "Rương kho báu";
                    if (block == Blocks.GOLD_ORE || block == Blocks.DEEPSLATE_GOLD_ORE) return "quặng Vàng";
                }
            }
        }
        return null;
    }

    public static boolean hasPriorityTask(Object entity) {
        if (!(entity instanceof Entity target)) return false;
        UUID id = target.getUuid();
        return SESSIONS.values().stream().anyMatch(session -> session.buddyId().equals(id)
                && (session.state() == State.FOLLOW || session.state() == State.GUIDE
                || session.state() == State.WORK || session.state() == State.GUARD
                || session.state() == State.DANCE || session.state() == State.CELEBRATE
                || session.state() == State.SIT));
    }

    private static MobEntity findBuddy(ServerWorld world, ServerPlayerEntity player) {
        return world.getEntitiesByClass(MobEntity.class, player.getBoundingBox().expand(BORYA_SEARCH_RANGE),
                mob -> mob.isAlive() && isBorya(mob)).stream().findFirst().orElse(null);
    }

    private static boolean isBorya(Entity entity) {
        for (Class< ? > type = entity.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getSimpleName().equals("BoryaEntity")) return true;
        }
        return false;
    }

    private static void tell(ServerPlayerEntity player, String message) {
        player.sendMessage(Text.literal("§d[Borya] §f" + message), false);
    }

    public static void suppressRainShelterGoals(MobEntity buddy) {
        if (buddy == null || !hasPriorityTask(buddy)) return;
        try {
            Object selector = null;
            for (java.lang.reflect.Field f : MobEntity.class.getDeclaredFields()) {
                if (f.getType() == net.minecraft.entity.ai.goal.GoalSelector.class) {
                    f.setAccessible(true);
                    selector = f.get(buddy);
                    break;
                }
            }
            if (selector == null) return;
            for (java.lang.reflect.Field f : net.minecraft.entity.ai.goal.GoalSelector.class.getDeclaredFields()) {
                if (Set.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object rawSet = f.get(selector);
                    if (rawSet instanceof Set goals) {
                        Iterator it = goals.iterator();
                        while (it.hasNext()) {
                            Object pg = it.next();
                            for (java.lang.reflect.Field gf : pg.getClass().getDeclaredFields()) {
                                if (net.minecraft.entity.ai.goal.Goal.class.isAssignableFrom(gf.getType())) {
                                    gf.setAccessible(true);
                                    Object g = gf.get(pg);
                                    if (g != null && g.getClass().getName().toLowerCase(Locale.ROOT).contains("shelter")) {
                                        ((net.minecraft.entity.ai.goal.Goal) g).stop();
                                        it.remove();
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
