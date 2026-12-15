package com.example.mimichat;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.example.mimichat.networking.GuidePayload;
import com.example.mimichat.natural.BoryaNaturalClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.entity.Entity;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class MimiChatClient implements ClientModInitializer {
    private static final double RANGE = 32.0;
    private static final Map<String, List<String>> TOPIC_LINES = new HashMap<>();
    private static final Set<String> STOP_WORDS = Set.of(
            "di", "khong", "ko", "ban", "toi", "minh", "cau", "oi", "nay", "nha", "nhe", "ve", "cho", "la", "co", "gi", "sao", "the", "vay", "duoc", "roi", "qua", "lam", "vo", "vao", "nao", "nua", "chua", "het", "tim", "choi", "dang", "thay"
    );

    private static Entity pendingBuddy = null;
    private static String pendingSubAction = null;
    private static String pendingBuddyName = "Borya";
    private static int actionStage = 0;

    @Override
    public void onInitializeClient() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> loadFromModAssets(client));
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> BoryaNaturalClient.onPlayerChat(message) && onChat(message));
        ClientTickEvents.END_CLIENT_TICK.register(MimiChatClient::onClientTick);
    }

        

                    private static int suppressWheelTicks = 0;
    private static long lastAutoHelpWoodTime = 0;
    private static void onClientTick(MinecraftClient client) {
        if (suppressWheelTicks > 0) {
            suppressWheelTicks--;
            if (client.currentScreen != null && client.currentScreen.getClass().getSimpleName().contains("Wheel")) {
                client.setScreen(null);
            }
        }
        // Cảm biến chủ động: Thấy chủ nhân đập gỗ là Borya tự chạy lại phụ một tay
              if (client.player != null && client.world != null && actionStage == 0
              && client.interactionManager != null && client.interactionManager.isBreakingBlock()
              && client.crosshairTarget instanceof net.minecraft.util.hit.BlockHitResult hit
              && client.world.getBlockState(hit.getBlockPos()).isIn(net.minecraft.registry.tag.BlockTags.LOGS)) {
            long now = System.currentTimeMillis();
            if (now - lastAutoHelpWoodTime > 15000) {
                Box near = client.player.getBoundingBox().expand(14.0);
                client.world.getOtherEntities(client.player, near, e -> e.isAlive() && e.getClass().getSimpleName().equals("BoryaEntity"))
                        .stream().findFirst().ifPresent(buddy -> {
                            lastAutoHelpWoodTime = now;
                            String name = buddy.hasCustomName() ? buddy.getCustomName().getString() : buddy.getName().getString();
                            showInWorldSpeech(client, buddy, name, "Thấy bạn đang chặt cây kìa, để mình chạy lại phụ một tay nhé!");
                            triggerTask(buddy, name, "wood");
                        });
            }
        }

        if (actionStage == 0 || pendingBuddy == null || client.player == null) return;
        try {
            if (actionStage == 1) {
                suppressWheelTicks = 20; // Chặn tuyệt đối bảng Wheel trong 1 giây sau khi chat lệnh
                Class<?> wheelAskClass = Class.forName("net.donila.friend.wheel.WheelAsk");
                Object askPayload = wheelAskClass.getConstructor(long.class).newInstance(Long.MIN_VALUE);
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        (net.minecraft.network.packet.CustomPayload) askPayload
                );
                actionStage = 2; // Đợi 1 tick cho Server mở phiên WheelAsk xong mới bắn WheelPick
            } else if (actionStage == 2) {
                String pickId = switch (pendingSubAction) {
                    case "wood" -> "дерево";
                    case "food" -> "еда";
                    case "fish" -> "рыба";
                    case "mine" -> "шахта";
                    case "farm" -> "урожай";
                    case "breed" -> "животные";
                    case "build" -> "строить";
                    case "cook" -> "готовить";
                    case "guard" -> "защищать";
                    case "store" -> "сундук";
                    case "home" -> "домой";
                    case "stay" -> "не_ходи";
                    case "follow" -> "иди_за_мной";
                    default -> "";
                };
                if (!pickId.isEmpty()) {
                    Class<?> wheelPickClass = Class.forName("net.donila.friend.wheel.WheelPick");
                    Object pickPayload = wheelPickClass.getConstructor(String.class, long.class)
                            .newInstance(pickId, Long.MIN_VALUE);
                    net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                            (net.minecraft.network.packet.CustomPayload) pickPayload
                    );
                }
                pendingBuddy = null;
                pendingSubAction = null;
                actionStage = 0;
            }
        } catch (Exception e) {
            pendingBuddy = null;
            pendingSubAction = null;
            actionStage = 0;
        }
    }


    



    
    private static void showInWorldSpeech(MinecraftClient client, Entity buddy, String name, String message) {
        boolean injected = false;
        try {
            for (Method m : buddy.getClass().getMethods()) {
                String mName = m.getName().toLowerCase(Locale.ROOT);
                Class<?>[] p = m.getParameterTypes();
                if ((mName.contains("say") || mName.contains("speak") || mName.contains("chat") || mName.contains("bubble") || mName.contains("dialogue") || mName.contains("message")) && p.length >= 1) {
                    if (p.length == 1 && p[0] == String.class) {
                        m.invoke(buddy, message);
                        injected = true;
                        break;
                    } else if (p.length == 1 && p[0] == Text.class) {
                        m.invoke(buddy, Text.literal(message));
                        injected = true;
                        break;
                    } else if (p.length == 2 && p[0] == String.class && p[1] == int.class) {
                        m.invoke(buddy, message, 120);
                        injected = true;
                        break;
                    } else if (p.length == 2 && p[0] == Text.class && p[1] == int.class) {
                        m.invoke(buddy, Text.literal(message), 120);
                        injected = true;
                        break;
                    }
                }
            }
            if (!injected) {
                for (Field f : buddy.getClass().getDeclaredFields()) {
                    f.setAccessible(true);
                    String fName = f.getName().toLowerCase(Locale.ROOT);
                    if (fName.contains("speech") || fName.contains("bubble") || fName.contains("dialogue") || fName.contains("chat") || fName.contains("phrase") || fName.contains("subtitle")) {
                        if (f.getType() == String.class) {
                            f.set(buddy, message);
                            injected = true;
                        } else if (f.getType() == Text.class) {
                            f.set(buddy, Text.literal(message));
                            injected = true;
                        }
                    } else if (fName.contains("timer") || fName.contains("tick") || fName.contains("duration")) {
                        if (f.getType() == int.class && f.getInt(buddy) == 0) {
                            f.setInt(buddy, 120);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        if (client.inGameHud != null) {
            client.inGameHud.setOverlayMessage(Text.literal("§d[" + name + "] §f" + message), false);
        }
    }

        private static void loadFromModAssets(MinecraftClient client) {
        TOPIC_LINES.clear();
        for (String t : List.of("WOOD", "MINE", "FOOD", "FISH", "FARM", "BREED", "BUILD", "GUARD", "COOK", "HOME",
                "GREETING", "FEELING", "JOKE", "WEATHER", "PRAISE", "MONSTER", "WORLD", "QUESTION", "CHAT")) {
            TOPIC_LINES.put(t, new ArrayList<>());
        }
        Set<String> uniqueAll = new LinkedHashSet<>();
        ResourceManager manager = client.getResourceManager();

        Map<Identifier, Resource> mdFiles = manager.findResources("lines", id -> id.getNamespace().equals("mcfriend") && id.getPath().endsWith(".md"));
        for (Resource res : mdFiles.values()) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(res.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String clean = cleanDialogueLine(line);
                    if (clean.length() >= 6) uniqueAll.add(clean);
                }
            } catch (Exception ignored) {}
        }

        manager.getResource(Identifier.of("mcfriend", "lang/vi_vn.json")).ifPresent(res -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(res.getInputStream(), StandardCharsets.UTF_8))) {
                extractJsonStrings(JsonParser.parseReader(reader), uniqueAll);
            } catch (Exception ignored) {}
        });

        for (String line : uniqueAll) {
            String norm = normalize(line);
            if (norm.contains("vong co") || norm.contains("bat tay") || norm.contains("phim k")) continue;
            TOPIC_LINES.get(classifyTopic(norm)).add(line);
        }
    }

    private static String classifyTopic(String norm) {
        if (hasAny(norm, "chat go", "don go", "cay coi", "rung", "riu", "than cay", "van go")) return "WOOD";
        if (hasAny(norm, "dao mo", "hang dong", "thit nguoi", "quang", "kim cuong", "sat", "han", "coc", "bong toi", "duoc")) return "MINE";
        if (hasAny(norm, "di san", "thit", "thuc an", "thien nhien", "dap", "banh mi", "tao", "doi bung", "no")) return "FOOD";
        if (hasAny(norm, "cau ca", "co the gay ra", "voi ca", "bai hat ho", "ho nuoc", "song", "bien")) return "FISH";
        if (hasAny(norm, "trong trot", "lam ruong", "lua mi", "hat giong", "thu hoach", "cuoc", "vuon", "hoa")) return "FARM";
        if (hasAny(norm, "chan nuoi", "con lon", "con bo", "con cuu", "con ga", "cho an", "thu cung")) return "BREED";
        if (hasAny(norm, "xay dung", "xay nha", "gach da", "cong trinh", "mai nha", "tuong", "cua")) return "BUILD";
        if (hasAny(norm, "bao ve", "quai vat", "chien dau", "dau nhau", "kiem", "cung", "zombie", "creeper", "skeleton")) return "MONSTER";
        if (hasAny(norm, "nau an", "nuong thit", "lo nung", "bep lua", "cam")) return "COOK";
        if (hasAny(norm, "ve nha", "can nha", "giuong", "nghi ngoi", "ngu")) return "HOME";
        if (hasAny(norm, "xin chao", "chao buoi", "gap lai", "tam biet", "hen gap")) return "GREETING";
        if (hasAny(norm, "buon", "vui", "met", "so hai", "co don", "cam giac", "tam su", "nho", "thich")) return "FEELING";
        if (hasAny(norm, "dua", "cuoi", "hai huoc", "ngoc", "luoi", "tro choi")) return "JOKE";
        if (hasAny(norm, "mua", "nang", "troi", "dem", "sang", "toi", "lanh", "nong", "gio")) return "WEATHER";
        if (hasAny(norm, "gioi", "tuyet", "cam on", "ban than", "tot bung", "giup do", "yeu quy")) return "PRAISE";
        if (hasAny(norm, "lang", "the gioi", "phieu luu", "kham pha", "duong di", "phuong huong")) return "WORLD";
        if (hasAny(norm, "tai sao", "la gi", "nhu the nao", "o dau", "khi nao", "co biet")) return "QUESTION";
        return "CHAT";
    }

    private static boolean hasAny(String text, String... keys) {
        for (String k : keys) if (text.contains(k)) return true;
        return false;
    }

    private static String cleanDialogueLine(String raw) {
        String s = raw.replaceAll("^[-*>#\\d.]+\\s*", "")
                      .replaceAll("\\[[^\\]]*\\]", "")
                      .replaceAll("<[^>]*>", "")
                      .replaceAll("\\s+", " ")
                      .trim();
        if (s.startsWith("\u0060\u0060\u0060") || s.startsWith("---") || s.matches(".*[а-яА-ЯёЁ]+.*") || s.contains("%s") || s.contains("{0}")) return "";
        return s;
    }

    private static void extractJsonStrings(JsonElement el, Set<String> uniqueAll) {
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            String clean = cleanDialogueLine(el.getAsString());
            if (clean.length() >= 8) uniqueAll.add(clean);
        } else if (el.isJsonArray()) {
            for (JsonElement item : el.getAsJsonArray()) extractJsonStrings(item, uniqueAll);
        } else if (el.isJsonObject()) {
            for (var entry : el.getAsJsonObject().entrySet()) extractJsonStrings(entry.getValue(), uniqueAll);
        }
    }

    private static boolean onChat(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || message == null) return true;
        String trimmed = message.trim();
        if (trimmed.isEmpty()) return true;

        Optional<Entity> target = findAddressedCompanion(client, trimmed);
        if (target.isEmpty()) return true;

        if (TOPIC_LINES.isEmpty() || TOPIC_LINES.get("CHAT").isEmpty()) loadFromModAssets(client);

        Entity buddy = target.get();
        String name = buddy.hasCustomName() ? buddy.getCustomName().getString() : buddy.getName().getString();
        String answer = handleCommandAndReply(buddy, trimmed, name);
        if (answer != null) {
    showInWorldSpeech(client, buddy, name, answer);
    return false;
}
    return true;

    }

    private static Optional<Entity> findAddressedCompanion(MinecraftClient client, String message) {
        String normalized = normalize(message);
        Box area = client.player.getBoundingBox().expand(RANGE);
        return client.world.getOtherEntities(client.player, area, e -> e.isAlive() && e.getClass().getSimpleName().equals("BoryaEntity")).stream()
                .filter(e -> {
                    String rawName = e.hasCustomName() ? e.getCustomName().getString() : e.getName().getString();
                    String name = normalize(rawName);
                    return !name.isBlank() && (normalized.equals(name)
                            || normalized.startsWith(name + " ")
                            || normalized.startsWith(name + ",")
                            || normalized.startsWith(name + "!"));
                })
                .min((a, b) -> Double.compare(a.squaredDistanceTo(client.player), b.squaredDistanceTo(client.player)));
    }
    private static String handleCommandAndReply(Entity buddy, String message, String name) {
        String text = normalize(message);
        String n = normalize(name);
        String rest = text.startsWith(n) ? text.substring(n.length()).replaceFirst("^[,!\\s]+", "").trim() : text;

        // 1. DỪNG DẪN ĐƯỜNG / DỪNG TÌM KIẾM (Ưu tiên kiểm tra trước tất cả các lệnh bắt đầu dẫn đường)
        if (hasPhrase(rest, "dung dan", "ngung dan", "thoi khong tim nua", "thoi khong dan nua", "dung dan duong", "ngung dan duong", "dung tim nua", "thoi khong dan", "dung tim", "ngung tim")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("stop"));
            return pick("Ok, mình dừng dẫn đường tại đây nhé!", "Rõ rồi! Mình dừng lại đây nhé!");
        }

        // 2. DỪNG YÊN / ĐỢI TẠI CHỖ
        if (hasPhrase(rest, "dung yen", "cho o day", "doi o day", "cho minh", "dung lai")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("stay"));
            triggerTask(buddy, name, "stay");
            return pick("Rõ rồi! Mình sẽ đứng yên ở đây chờ bạn quay lại!", "Ok, mình không chạy lung tung đâu!");
        }
        // 2.5. LƯU NHÀ, DẪN VỀ NHÀ, HỎI VỊ TRÍ & HƯỚNG DẪN LỆNH MỚI
        if (hasPhrase(rest, "nho nha", "luu nha", "luu toa do", "day la can cu", "nho cho nay")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("sethome"));
            return "Để mình đánh dấu tọa độ căn cứ ở đây vào sổ mèo nhé!";
        }
        if (hasPhrase(rest, "dan ve nha", "quay ve nha", "ve can cu", "tim duong ve nha")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("home"));
            return "Ok luôn! Để mình dẫn chủ nhân quay về căn cứ đã lưu nhé!";
        }
        if (hasPhrase(rest, "dang o dau", "vi tri", "toa do", "trang thai")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("where"));
            return "Mình đây! Để mình báo tọa độ ngay nhé!";
        }
        if (hasPhrase(rest, "giup gi duoc", "lam duoc gi", "danh sach lenh", "huong dan")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("help"));
            return "Đây là toàn bộ các lệnh mình hỗ trợ nè!";
        }
        // 2.6. BIỂU CẢM HÀNH ĐỘNG (NHẢY, ĂN MỪNG, NGỒI, ĐỨNG IM)
        if (hasPhrase(rest, "nhay", "nhay mua", "dieu nhay", "nhay di")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("dance"));
            return pick("Lên nhạc nào! Xem điệu nhảy mèo của mình nè!", "Ok luôn! Nhảy một điệu cho đỡ mỏi chân nha!");
        }
        if (hasPhrase(rest, "an mung", "quay len", "hoan ho", "chuc mung")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("celebrate"));
            return pick("Hoan hô! Quẩy lên thôi chủ nhân ơi!", "Tuyệt vời quá! Ăn mừng chiến thắng nào!");
        }
        if (hasPhrase(rest, "ngoi", "ngoi xuong", "nghi chan")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("sit"));
            return pick("Được thôi, mình ngồi xuống nghỉ chút cho đỡ mỏi bốn chân!", "Ok chủ nhân, mình ngồi ngay đây!");
        }
        if (hasPhrase(rest, "dung im", "bat dong", "nghiem")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("freeze"));
            return "Rõ! Mình đứng im như tượng luôn đây!";
        }

        // 3. HỎI TRẠNG THÁI / KHOẢNG CÁCH
        if (hasPhrase(rest, "bao xa", "sap toi chua", "toi chua", "con xa khong")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("status"));
            return pick("Để mình ngó xem còn bao xa nữa nhé!");
        }

        // 4. TÁCH BẠCH RÕ LỆNH TÌM ĐỊA ĐIỂM (NGÔI LÀNG, HẦM MỎ, KHU RỪNG: GẦN NHẤT vs MỚI KHÁC KHI CÓ "KHÁC")
        boolean isNew = rest.contains("khac");
        if (hasPhrase(rest, "tim lang", "dan den lang", "dan toi lang", "ngoi lang", "village", "lang khac")) {
            if (isNew) {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("village:new"));
                return pick("Ok, để mình dò tìm một ngôi làng mới khác ở phía xa xem sao!");
            } else {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("village"));
                return pick("Được thôi, để mình dò xem quanh đây có ngôi làng nào gần nhất không nhé!");
            }
        }
        if (hasPhrase(rest, "tim ham mo", "tim mo", "ham mo", "khu mo", "mineshaft", "mo khac")) {
            if (isNew) {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("mineshaft:new"));
                return pick("Được luôn, mình sẽ tìm một khu mỏ mới khác hẳn chỗ cũ nhé!");
            } else {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("mineshaft"));
                return pick("Để mình dò đường tới khu mỏ gần nhất cho chủ nhân nhé!");
            }
        }
        if (hasPhrase(rest, "tim rung", "khu rung", "forest", "rung khac", "rung")) {
            if (isNew) {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("forest:new"));
                return pick("Ok, để mình tìm một khu rừng mới khác nhé!");
            } else {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("forest"));
                return pick("Để mình dò xem quanh đây có khu rừng nào gần nhất không nhé!");
            }
        }

        // 5. DẪN ĐƯỜNG PHIÊU LƯU / KHÁM PHÁ VÙNG ĐẤT MỚI
        if (hasPhrase(rest, "di phieu luu", "kham pha", "dan duong", "dan di tim", "dan minh di", "di choi", "dao choi")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("explore"));
            return pick("Đi thôi! Để mình chạy trước dẫn đường cho bạn khám phá vùng đất mới nhé!");
        }

        if (hasPhrase(rest, "dao go", "chat go", "chat cay", "lay go", "tim go", "kiem go", "don go")) {
            String woodAccept = BoryaConditionChecker.hasAxe(buddy)
                    ? "Ok luôn! Để mình cầm rìu chạy đi chặt gỗ phụ bạn liền!"
                    : "Được, mình sẽ phụ chặt cây ngay! Nếu có rìu thì sẽ càng tốt hơn nữa đó!";
            return executeTaskWithContext(buddy, name, "wood", "WOOD", rest, woodAccept,
                    "Hôm nay mình hơi mệt rồi, cho mình nghỉ chút rồi lát chặt gỗ sau nhé!");
        }
        if (hasPhrase(rest, "di san", "tim do an", "kiem do an", "doi qua", "tim thuc an", "san thit", "kiem thit"))
            return executeTaskWithContext(buddy, name, "food", "FOOD", rest, "Rõ rồi! Để mình đi săn kiếm chút đồ ăn cho tụi mình nhé!", "Mình đang hơi lười chạy nhảy, cho mình nghỉ xíu rồi đi săn sau nha!");
        if (hasPhrase(rest, "cau ca", "bat ca"))
            return executeTaskWithContext(buddy, name, "fish", "FISH", rest, "Ok luôn! Để mình ra bờ sông câu ít cá về nhé!", "Hôm nay mình hơi lười ngồi câu cá rồi, lát nữa đi sau nhé!");
        if (hasPhrase(rest, "dao mo", "vo hang", "vao hang", "xuong ham", "vo da", "dao da", "tim kim cuong", "di mine"))
            return executeTaskWithContext(buddy, name, "mine", "MINE", rest, "Ok luôn! Mình xuống hầm đào ít quặng về ngay đây!", "Dưới hầm tối lắm, hôm nay mình hơi mệt nên chưa muốn xuống...");
        if (hasPhrase(rest, "lam ruong", "trong cay", "trong lua", "lam vuon", "thu hoach"))
            return executeTaskWithContext(buddy, name, "farm", "FARM", rest, "Ok luôn! Để mình ra ruộng chăm sóc cây trồng nhé!", "Tay mình đang mỏi quá, lát nữa mình ra vườn làm sau nhé!");
        if (hasPhrase(rest, "chan nuoi", "cho an", "nuoi thu", "nhan giong"))
            return executeTaskWithContext(buddy, name, "breed", "BREED", rest, "Ok luôn! Để mình đi cho đám vật nuôi ăn nhé!", "Hôm nay mình hơi mệt, lát nữa mình đi chăm đàn thú sau nhé!");
        if (hasPhrase(rest, "xay nha", "xay dung", "dung nha", "xay cong trinh", "cu tru"))
            return executeTaskWithContext(buddy, name, "build", "BUILD", rest, "Tuân lệnh! Để mình bắt tay vào xây dựng ngay đây!", "Xây dựng tốn sức lắm, cho mình nghỉ ngơi chút rồi làm nhé!");
                if (hasPhrase(rest, "bao ve", "danh quai", "chien dau", "ho ve", "canh gac")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("guard"));
            return executeTaskWithContext(buddy, name, "guard", "GUARD", rest, "Rõ rồi! Mình sẽ đứng cạnh bảo vệ bạn hết mình!", "Mình đang hơi run, để mình lấy lại bình tĩnh rồi chiến đấu nhé!");
        }

        if (hasPhrase(rest, "nau an", "nuong thit", "nuong ca", "nau do an", "lam do an"))
            return executeTaskWithContext(buddy, name, "cook", "COOK", rest, "Ok luôn! Để mình nhóm lửa nướng đồ ăn thơm phức cho nhé!", "Hôm nay mình hơi mỏi tay, lát nữa mình nấu ăn sau nhé!");

        if (hasPhrase(rest, "cat do", "don tui", "bo vao ruong", "cat vao ruong")) {
            triggerTask(buddy, name, "store");
            return pick("Ok luôn! Để mình chạy đi cất bớt đồ vào rương cho gọn nhé!", "Tuân lệnh! Mình dọn túi ngay đây!");
        }

        if (hasPhrase(rest, "di theo", "theo toi", "theo minh", "di cung", "lai day", "bam theo", "qua day")) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("follow"));
            triggerTask(buddy, name, "follow");
            return pick("Tuân lệnh! Mình đi theo bạn ngay đây!", "Ok luôn, mình bám sát bạn liền nè!");
        }

        if (hasPhrase(rest, "ve nha", "go home", "nghi ngoi")) {
            triggerTask(buddy, name, "home");
            return pick("Rõ rồi! Mình chạy về nhà nghỉ ngơi đây!", "Ok, mình về nhà trước nhé!");
        }

        if (rest.isEmpty()) return pick("Mình nghe đây! Bạn cần nhờ mình việc gì nè?", "Ơi, mình ở ngay cạnh bạn đây!");
        if (hasPhrase(rest, "chao", "xin chao", "hello", "hi", "helo")) return pick("Chào bạn nha! Hôm nay tụi mình làm gì đây?", "Hello! Chúc bạn một ngày phiêu lưu vui vẻ nhé!");
        if (hasPhrase(rest, "khoe khong", "khoe ko", "the nao", "on khong", "sao roi")) return pick("Mình khỏe re luôn! Sẵn sàng làm việc giúp bạn rồi!", "Mình ổn lắm, cảm ơn bạn đã hỏi thăm nha!");

        String loreReply = findBestLoreLine(classifyTopic(rest), rest);
        if (loreReply != null) return loreReply;

        return null;

    }

    private static String executeTaskWithContext(Entity buddy, String name, String action, String topic, String rest, String fallbackAccept, String fallbackRefuse) {
        String denyReason = BoryaConditionChecker.checkActionCondition(buddy, action);
        if (denyReason != null) return denyReason;
        if (ThreadLocalRandom.current().nextInt(100) < 75) {
            triggerTask(buddy, name, action);
            if ("wood".equals(action) && !BoryaConditionChecker.hasAxe(buddy)) return fallbackAccept;
            String contextualLine = findBestLoreLine(topic, rest);
            return contextualLine != null ? contextualLine : fallbackAccept;
        } 
        return fallbackRefuse;
    }

    private static String findBestLoreLine(String topic, String queryNorm) {
        List<String> pool = TOPIC_LINES.getOrDefault(topic, Collections.emptyList());
        if (pool.isEmpty()) pool = TOPIC_LINES.getOrDefault("CHAT", Collections.emptyList());
        if (pool.isEmpty()) return null;

        String[] words = Arrays.stream(queryNorm.split("\\s+"))
                .filter(w -> w.length() >= 2 && !STOP_WORDS.contains(w))
                .toArray(String[]::new);

        List<String> bestMatches = new ArrayList<>();
        int maxScore = 0;

        for (String line : pool) {
            String normLine = normalize(line);
            int score = 0;
            for (int i = 0; i < words.length; i++) {
                if (normLine.contains(words[i])) score += 2;
                if (i + 1 < words.length && normLine.contains(words[i] + " " + words[i + 1])) score += 5;
            }
            if (score > maxScore) {
                maxScore = score;
                bestMatches.clear();
                bestMatches.add(line);
            } else if (score == maxScore && score > 0) {
                bestMatches.add(line);
            }
        }
             if (!bestMatches.isEmpty() && maxScore >= 2) return bestMatches.get(ThreadLocalRandom.current().nextInt(bestMatches.size()));
             return null;


    }

    private static void triggerTask(Entity buddy, String name, String subAction) {
        if (!"follow".equals(subAction) && !"stay".equals(subAction)) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new GuidePayload("work"));
        }
        pendingBuddy = buddy;
        pendingBuddyName = name;
        pendingSubAction = subAction;
        actionStage = 1;
    }

    private static String pick(String... options) {
        return options[ThreadLocalRandom.current().nextInt(options.length)];
    }

    private static boolean hasPhrase(String text, String... phrases) {
        String padded = " " + text.replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim() + " ";
        for (String p : phrases) if (padded.contains(" " + p + " ")) return true;
        return false;
    }

    private static String normalize(String input) {
        String decomposed = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}+", "").replace('đ', 'd').trim().replaceAll("\\s+", " ");
    }
}
