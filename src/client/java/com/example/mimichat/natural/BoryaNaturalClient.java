package com.example.mimichat.natural;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Random;

/** Client-side companion personality layer. It does not alter MimiChat task/network handling. */
public final class BoryaNaturalClient implements ClientModInitializer {
    private static final Random RANDOM = new Random();
    private static final long SCAN_INTERVAL_MS = 750L;
    private static final long GREETING_DELAY_MS = 3_000L;
    private static final long REPLY_COOLDOWN_MS = 1_500L;
    private static final long FOLLOW_UP_WINDOW_MS = 45_000L;
    private static final long EVENT_COOLDOWN_MS = 18_000L;
    private static final long AUTONOMOUS_MIN_MS = 95_000L;
    private static final long AUTONOMOUS_JITTER_MS = 65_000L;
    private static final double BORYA_RANGE = 24.0;

    private static long lastScanAt, firstSeenAt, nextReplyAt, nextAutonomousAt;
    private static long lastPlayerMessageAt, lastEventAt, lastSaveAt;
    private static boolean boryaNearby, greetedThisSession, hadLowHealth, wasInDanger, wasSprinting;
    private static float previousHealth = -1.0f;
    private static int previousHunger = -1;
    private static String previousDimension = "", previousBiome = "", lastLine = "";
    private static long lastLoggedDay = -1L;
    private static int conversationTurns;
    private static String lastConversationTopic = "trò chuyện";

    @Override
    public void onInitializeClient() {
        BoryaMemoryStore.load();
        ClientTickEvents.END_CLIENT_TICK.register(BoryaNaturalClient::onClientTick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> BoryaMemoryStore.save());
    }

    public static boolean onPlayerChat(String rawMessage) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || rawMessage == null || rawMessage.isBlank()) return true;
        String message = normalize(rawMessage);
        if (!hasNearbyBorya(client)) return true;

        // Tự động ghi nhận kỷ niệm khi người chơi giao việc hoặc dẫn đường (rồi nhường lệnh cho MimiChat xử lý)
        if (containsAny(message,
                "chat go", "chat cay", "don go", "don cay", "lay go", "tim go", "kiem go",
                "dao mo", "dao da", "khai khoang", "xuong ham", "vao hang", "vo hang", "vo da", "tim kim cuong", "di mine",
                "di san", "kiem an", "san ban", "san thit", "tim do an", "kiem do an", "doi qua", "tim thuc an", "kiem thit",
                "cau ca", "bat ca",
                "trong trot", "trong cay", "lam ruong", "gieo hat", "thu hoach", "trong lua", "lam vuon",
                "chan nuoi", "cho an", "nuoi thu", "nhan giong",
                "xay nha", "xay dung", "dung nha", "xay cong trinh", "cu tru",
                "nau an", "nuong thit", "nuong ca", "nau do an", "lam do an",
                "bao ve", "canh gac", "danh quai", "chien dau", "ho ve",
                "cat do", "bo vao ruong", "don tui", "cat vao ruong",
                "ve nha", "go home",
                "dung yen", "dung lai", "cho o day", "doi o day", "cho minh",
                "di theo", "theo minh", "theo toi", "di cung", "lai day", "bam theo", "qua day",
                "dung dan", "ngung dan", "thoi khong tim nua", "thoi khong dan nua", "dung dan duong", "ngung dan duong", "dung tim nua", "thoi khong dan", "dung tim", "ngung tim",
                "tim lang", "dan den lang", "dan toi lang", "ngoi lang", "village", "lang khac",
                "tim ham mo", "tim mo", "ham mo", "khu mo", "mineshaft", "mo khac",
                "tim rung", "khu rung", "forest", "rung khac", "rung",
                "phieu luu", "dan duong", "kham pha", "dan di tim", "dan minh di", "di choi", "dao choi",
                "bao xa", "sap toi chua", "toi chua", "con xa khong")) {
            if (addressesBorya(message)) {
                String cleanTask = rawMessage.replaceFirst("(?i)^borya[,:\\s]*", "").trim();
                if (!cleanTask.isEmpty()) {
                    BoryaMemoryStore.remember("Cùng chủ nhân thực hiện: " + cleanTask + ".");
                }
            }
            return true;
        }

        long now = System.currentTimeMillis();
        boolean addressed = addressesBorya(message);
        boolean continuingConversation = addressed && conversationTurns > 0
                && now - lastPlayerMessageAt <= FOLLOW_UP_WINDOW_MS;
        if (!addressed && !continuingConversation) return true;
        if (now < nextReplyAt) return true;
        nextReplyAt = now + REPLY_COOLDOWN_MS;
        lastPlayerMessageAt = now;
        nextAutonomousAt = now + AUTONOMOUS_MIN_MS;
        conversationTurns++;

        String playerName = client.player.getName().getString();
        BoryaMemoryStore.setPlayerName(playerName);

        // Tính năng "Ghi 1 được nhiều": Người chơi chủ động dặn Borya ghi nhớ bất kỳ điều gì
        String customNote = extractCustomMemory(rawMessage);
        if (customNote != null) {
            BoryaMemoryStore.remember("Chủ nhân dặn nhớ: " + customNote);
            BoryaMemoryStore.save();
            client.player.sendMessage(Text.literal("<" + playerName + "> " + rawMessage), false);
            say(client, "Ghi sổ mèo rồi nhé! Tôi sẽ nhớ kỹ chuyện \"" + customNote + "\" này.");
            return false;
        }

        String detectedTopic = detectTopic(message);
        String topic = detectedTopic.equals("trò chuyện") && continuingConversation
                ? lastConversationTopic : detectedTopic;
        lastConversationTopic = topic;
        BoryaMemoryStore.conversation(topic);
        String reply = makeReply(message, topic, playerName);
        if (reply != null) {
            client.player.sendMessage(Text.literal("<" + playerName + "> " + rawMessage), false);
            say(client, reply);
            return false;
        }
        return true;
    }

    private static String extractCustomMemory(String raw) {
        String lower = normalize(raw);
        if (!containsAny(lower, "nho la", "ghi nho", "dung quen", "luu ky niem", "nho giup")) return null;
        String cleaned = raw.replaceFirst("(?i)^.*?(nhớ là|nho la|ghi nhớ|ghi nho|đừng quên|dung quen|lưu kỷ niệm|lưu kỉ niệm|nhớ giúp|nho giup)[:\\s,-]*", "").trim();
        return cleaned.length() >= 3 ? cleaned : null;
    }

    private static void onClientTick(MinecraftClient client) {
        if (client.player == null || client.world == null || client.isPaused()) return;
        long now = System.currentTimeMillis();
        if (now - lastScanAt < SCAN_INTERVAL_MS) return;
        lastScanAt = now;

        boolean found = hasNearbyBorya(client);
        if (!found) {
            boryaNearby = false;
            firstSeenAt = 0L;
            previousHealth = -1.0f;
            previousHunger = -1;
            wasInDanger = false;
            wasSprinting = false;
            return;
        }

        if (!boryaNearby) {
            boryaNearby = true;
            firstSeenAt = now;
            previousHealth = client.player.getHealth();
            previousHunger = client.player.getHungerManager().getFoodLevel();
            hadLowHealth = previousHealth <= client.player.getMaxHealth() * 0.35f;
            wasInDanger = hasNearbyHostile(client, 9.0);
            wasSprinting = client.player.isSprinting();
            if (hadLowHealth) event(client, now, "Khoan đã! Chủ nhân đang ít máu quá. Lùi lại hồi phục nhé, tôi không muốn mất đồng đội đâu!");
            else if (previousHunger <= 6) event(client, now, "Chủ nhân đói rồi kìa. Kiếm thức ăn trước đã nhé. Nếu có cá thì tôi cũng không phản đối!");
        }

        String dimension = client.world.getRegistryKey().getValue().toString();
        long day = (client.world.getTimeOfDay() / 24_000L) + 1L;
        BoryaMemoryStore.adventure(dimension, day);

        // Tự động ghi nhật ký khi sang ngày mới hoặc đặt chân tới vùng đất (Biome) mới
        String biome = client.world.getBiome(client.player.getBlockPos()).getKey()
                .map(k -> k.getValue().getPath().replace('_', ' ')).orElse("");
        if (day != lastLoggedDay) {
            lastLoggedDay = day;
            BoryaMemoryStore.remember("Ngày thứ " + day + " đồng hành cùng chủ nhân" + (biome.isEmpty() ? "." : " tại vùng " + biome + "."));
        } else if (!biome.isEmpty() && !biome.equals(previousBiome)) {
            BoryaMemoryStore.remember("Đặt chân tới vùng đất mới: " + biome + " (Ngày " + day + ").");
        }
        previousBiome = biome;

        observeEvents(client, now, dimension);
        previousDimension = dimension;

        if (!greetedThisSession && firstSeenAt > 0L && now - firstSeenAt >= GREETING_DELAY_MS) {
            greetedThisSession = true;
            BoryaMemoryStore.mood("vui vẻ");
            say(client, pick(
                    "Ồ, chủ nhân đây rồi! Tôi đang canh chừng... và tuyệt đối không nghĩ về cá.",
                    "Cuối cùng cũng gặp chủ nhân! Hôm nay ta đi đâu? Tôi đã chuẩn bị tinh thần, gần như thế.",
                    "Tôi vẫn ở đây nhé. Một người bạn tốt luôn biết chờ... miễn là không quá lâu!"));
            lastPlayerMessageAt = now;
            nextAutonomousAt = now + AUTONOMOUS_MIN_MS;
        }

        if (now - lastSaveAt >= 30_000L) {
            BoryaMemoryStore.save();
            lastSaveAt = now;
        }

        if (now < nextAutonomousAt || now - lastPlayerMessageAt < 25_000L || now - lastEventAt < 10_000L) return;
        nextAutonomousAt = now + AUTONOMOUS_MIN_MS + RANDOM.nextInt((int) AUTONOMOUS_JITTER_MS);
        String remark = chooseContextualRemark(client);
        if (remark != null) {
            say(client, remark);
            lastPlayerMessageAt = now;
        }
    }

        

    private static void observeEvents(MinecraftClient client, long now, String dimension) {
        float health = client.player.getHealth();
        int hunger = client.player.getHungerManager().getFoodLevel();
        boolean danger = hasNearbyHostile(client, 9.0);
        boolean sprinting = client.player.isSprinting();

        if (previousHealth >= 0 && health < previousHealth - 3.0f && health <= client.player.getMaxHealth() * 0.60f) {
            hadLowHealth = true;
            BoryaMemoryStore.mood("lo lắng");
            BoryaMemoryStore.remember("Chủ nhân từng bị thương nặng khi Borya ở bên cạnh.");
            event(client, now, pick("Này! Chủ nhân vừa làm tôi hết hồn. Lùi lại hồi phục đi!", "Tôi đề nghị chiến thuật mới: đừng để thanh máu biến mất. Tôi quý đồng đội của mình."));
        } else if (hadLowHealth && previousHealth >= 0 && health > previousHealth + 2.0f) {
            hadLowHealth = false;
            BoryaMemoryStore.mood("nhẹ nhõm");
            BoryaMemoryStore.rescue("Chúng ta đã vượt qua một phen nguy hiểm và chủ nhân hồi phục.");
            event(client, now, pick("Phù... khá hơn rồi! Tôi đã chuẩn bị bài diễn văn tưởng niệm hơi sớm.", "Tốt! Chủ nhân hồi phục rồi. Tim mèo của tôi có thể đập bình thường trở lại."));
        }
        if (previousHunger >= 0 && previousHunger > 6 && hunger <= 6)
            event(client, now, pick("Bụng chủ nhân vừa chuyển sang chế độ báo động. Kiếm đồ ăn thôi!", "Tôi nghe tiếng bụng réo. Hoặc đó là bụng tôi. Dù sao cũng cần thức ăn."));
        if (danger && !wasInDanger)
            event(client, now, pick("Có quái vật gần đây! Tôi sẽ để mắt xung quanh. Chủ nhân nhớ cẩn thận.", "Tôi không muốn làm hỏng cuộc vui, nhưng rắc rối đang đi về phía chúng ta."));
        if (!previousDimension.isBlank() && !dimension.equals(previousDimension)) {
            BoryaMemoryStore.remember("Chúng ta vừa chuyển sang " + dimension + ".");
            event(client, now, "Ồ, một nơi mới! Tôi sẽ ghi nhớ chuyến đi này. Hy vọng nơi này có cá.");
        }
        double distSq = client.world.getOtherEntities(client.player, client.player.getBoundingBox().expand(BORYA_RANGE), BoryaNaturalClient::isBoryaEntity)
        .stream().mapToDouble(e -> e.squaredDistanceTo(client.player)).min().orElse(0.0);
        if (sprinting && distSq > 144.0 && now - lastEventAt >= 120_000L)
        event(client, now, "Chủ nhân chạy nhanh quá! Đợi tôi với, tôi có bốn chân nhưng không có thanh thể lực vô hạn đâu!");

        wasInDanger = danger;
        wasSprinting = sprinting;
        previousHealth = health;
        previousHunger = hunger;
    }

    private static void event(MinecraftClient client, long now, String line) {
        if (now - lastEventAt < EVENT_COOLDOWN_MS) return;
        lastEventAt = now;
        lastPlayerMessageAt = now;
        nextAutonomousAt = now + AUTONOMOUS_MIN_MS;
        say(client, line);
    }

    private static boolean hasNearbyBorya(MinecraftClient client) {
        if (client.player == null || client.world == null) return false;
        Box area = client.player.getBoundingBox().expand(BORYA_RANGE);
        return !client.world.getOtherEntities(client.player, area, BoryaNaturalClient::isBoryaEntity).isEmpty();
    }

    private static boolean isBoryaEntity(Entity entity) {
        // Verified against the supplied mcfriend 1.5.1 JAR: net.donila.friend.entity.BoryaEntity.
        for (Class<?> type = entity.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getSimpleName().equals("BoryaEntity")) return true;
        }
        return false;
    }

    private static boolean hasNearbyHostile(MinecraftClient client, double radius) {
        Box area = client.player.getBoundingBox().expand(radius);
        return !client.world.getOtherEntities(client.player, area, entity -> entity instanceof HostileEntity).isEmpty();
    }

    private static String makeReply(String message, String topic, String playerName) {
        int bond = BoryaMemoryStore.relationship();
        if (containsAny(message, "con nua", "ke tiep", "roi sao", "sao nua", "noi tiep", "y la", "that a", "vi sao")) {
            String recalled = BoryaMemoryStore.recall(message, topic);
            if (!recalled.isBlank()) return "À, chuyện chúng ta đang nói là " + recalled + ". Chủ nhân muốn nghe thêm thì tôi vẫn đang nghe đây!";
            return "Ý chủ nhân là muốn tôi nói rõ hơn về " + topic + " phải không? Tôi đang nghe đây.";
        }
        if (containsAny(message, "chao", "hello", "hi", "hey"))
            return pick("Chào " + playerName + "! Tôi đây. Tai vẫn dựng, bụng vẫn đói, tinh thần đang tải.",
                    "Hôm nay ta định làm chuyện vĩ đại gì... ngoài việc sống sót?", "Tôi đã sẵn sàng. À, sẵn sàng sau khi ăn nhẹ.");
        if (containsAny(message, "cam on", "thank", "thanks")) {
            BoryaMemoryStore.trust(1, "Chủ nhân đã cảm ơn Borya.");
            return pick("Không có gì! Ghi công cho tôi bằng một miếng cá là được.", "Đừng khách sáo. Tôi làm vì tình bạn... và phụ cấp cá.");
        }
        if (containsAny(message, "xin loi", "sorry", "tha loi"))
            return pick("Được rồi, tôi tha thứ. Nhưng trí nhớ mèo thì dai lắm nhé.", "Không sao. Tôi sẽ chỉ nhắc chuyện này... khoảng vài trăm lần thôi.");
        if (containsAny(message, "do ngu", "ngoc", "vo dung", "an hai")) {
            BoryaMemoryStore.joke();
            BoryaMemoryStore.mood("hờn dỗi giả vờ");
            return pick("Tôi không ngốc. Tôi chỉ đang thử nghiệm một chiến thuật rất khó hiểu.", "Bộ phận tự ái đang xử lý góp ý của chủ nhân...", "Tôi là chuyên gia nghỉ ngơi cấp cao, xin đừng nhầm lẫn.");
        }
        if (containsAny(message, "ten toi", "ten minh", "toi ten gi", "nho ten"))
            return "Chủ nhân là " + playerName + ". Tôi nhớ chứ! Mèo có thể quên bữa sáng, nhưng không quên đồng đội.";
        if (containsAny(message, "ban nho", "nho gi", "ky niem", "ki niem", "lan truoc", "borya nho", "borya nho la", "ki niem cua chung ta", "ky niem cua chung ta"))
            return BoryaMemoryStore.memorySummary();
        if (containsAny(message, "quan he", "ban be", "than thiet", "tin toi"))
            return "Tôi nghĩ chúng ta là " + BoryaMemoryStore.relationshipDescription() + ". Độ thân thiết: " + bond + "/100. Đừng để con số đó làm chủ nhân kiêu ngạo nhé!";
        if (containsAny(message, "cam xuc", "tam trang", "vui khong", "buon khong"))
            return "Hiện tại tôi đang " + BoryaMemoryStore.mood() + ". Có chủ nhân ở đây thì chuyến đi cũng vui hơn.";
        if (containsAny(message, "so thich", "thich gi", "mon an yeu thich"))
            return "Tôi thích cá, những chuyến phiêu lưu an toàn và đồng đội biết nhìn đường trước khi đào xuống chân mình.";
        if (containsAny(message, "bao nhieu lan", "noi chuyen bao lau", "so lan"))
            return "Chúng ta đã trò chuyện " + BoryaMemoryStore.conversations() + " lần theo trí nhớ của tôi. Và tôi vẫn chưa được trả lương bằng cá!";
        if (containsAny(message, "di dau", "lam gi", "ke hoach", "tiep theo"))
            return pick("Kế hoạch: khám phá, giúp đỡ, rồi tìm chỗ nào có đồ ăn.", "Ta có thể đi phiêu lưu. Nhưng lần này nhớ đánh dấu đường về nhé.", "Tôi đề xuất thám hiểm. Nếu gặp hang sâu, chủ nhân đi trước nhé!");
        if (containsAny(message, "met", "buon ngu", "nghi ngoi"))
            return pick("Nghỉ một lát cũng được. Anh hùng kiệt sức thì ai mang cá cho tôi?", "Tôi ủng hộ nghỉ ngơi. Đây là quyết định chiến thuật, không phải lười đâu.");
        if (containsAny(message, "yeu", "gioi", "tot lam", "gioi lam", "khen"))
            return pick("Tôi biết mà! Cứ khen tiếp đi, lông tôi sắp bóng lên rồi.", "Cảm ơn! Tôi sẽ cố giữ phong độ... ít nhất đến bữa tối.");
        if (containsAny(message, "ca", "do an", "thuc an", "doi bung"))
            return pick("Tôi nghe thấy từ khóa quan trọng: đồ ăn. Xin hãy nói tiếp.", "Nếu đó là cá thì câu trả lời là có. Nếu là rau... tôi cần suy nghĩ.");
        if (containsAny(message, "ke chuyen", "chuyen gi", "tam su"))
            return pick("Có lần tôi thấy một con creeper nhìn chủ nhân. Tôi nghĩ nó muốn kết bạn. Rồi nó phát nổ. Tình bạn thật khó hiểu.",
                    "Tôi từng định đếm sao trên trời, nhưng ngủ quên ở ngôi sao thứ ba.",
                    "Bí mật nhé: mỗi lần chủ nhân đào quặng, tôi cũng đang tìm kho báu. Kho báu ấy tên là cá.");
        if (topic.equals("phiêu lưu")) return "Khám phá à? Tôi thích những nơi mới. Nhưng nhớ đánh dấu đường về nhé.";
        if (topic.equals("nguy hiểm")) return "Cứ bình tĩnh và quan sát xung quanh. Tôi sẽ ở cạnh chủ nhân.";
        if (topic.equals("khai khoáng")) return "Đào mỏ thì nhớ mang đuốc và để ý đường về. Tôi không muốn phải tìm chủ nhân trong bóng tối.";
        if (topic.equals("xây dựng")) return "Xây nhà à? Tôi phụ trách kiểm tra chất lượng... và nằm thử chiếc giường.";
        if (conversationTurns % 5 == 0) return "Nói chuyện với chủ nhân vui thật. Tôi vừa lưu thêm một kỷ niệm đấy.";
        return null;

    }

    private static String chooseContextualRemark(MinecraftClient client) {
        if (client.player.getHealth() <= client.player.getMaxHealth() * 0.35f)
            return pick("Chủ nhân, máu thấp rồi! Lùi lại hồi phục đi!", "Tôi không muốn chuyến phiêu lưu kết thúc sớm đâu. Cẩn thận nhé!");
        if (client.player.getHungerManager().getFoodLevel() <= 6)
            return pick("Chủ nhân đói rồi kìa. Kiếm thức ăn thôi! Nếu có cá thì càng tốt.", "Bụng chủ nhân đang réo. Tôi đề nghị họp khẩn về đồ ăn.");
        if (client.world.isThundering()) return pick("Sấm sét! Tìm mái nhà thôi. Bộ lông này không chống được thời tiết đâu.", "Trời giông rồi. Tôi xin phép chuyển sang chế độ mèo trong nhà.");
        if (client.world.isRaining()) return pick("Mưa nữa rồi... lông tôi vừa mất độ phồng.", "Tôi không ngại phiêu lưu, nhưng mưa hơi thiếu tôn trọng bộ lông.");
        long time = client.world.getTimeOfDay() % 24_000L;
        if (time >= 13_000L && time <= 22_000L) return pick("Trời tối rồi. Đi cạnh tôi nhé, bóng đêm thường có nhiều thứ không thân thiện.", "Ban đêm là thời điểm tuyệt vời để... ở gần nguồn sáng.");
        if (hasNearbyHostile(client, 9.0)) return "Có thứ không thân thiện ở gần! Tôi sẽ cảnh giác. Chủ nhân cũng vậy nhé.";
        if (BoryaMemoryStore.relationship() >= 25 && RANDOM.nextInt(4) == 0)
            return pick("Chúng ta đã đi cùng nhau khá lâu rồi nhỉ? Tôi thấy vui vì có đồng đội như chủ nhân.", "Tôi bắt đầu quen với những chuyến đi cùng chủ nhân. Đừng kể ai câu sến súa này.");
        if (RANDOM.nextInt(5) == 0)
            return pick("Tôi vừa nghe thấy tiếng gì đó. Có thể là gió... hoặc cá đang gọi tôi.", "Nếu hôm nay tìm được kho báu, tôi xin nhận quyền kiểm kê toàn bộ cá.", "Tôi đang quan sát chiến trường. Thứ nguy hiểm nhất hiện tại là bụng đói của tôi.");
        return null;
    }

    private static String detectTopic(String message) {
        if (containsAny(message, "hang", "mo", "quang", "diamond", "mỏ")) return "khai khoáng";
        if (containsAny(message, "lang", "kham pha", "phieu luu", "di xa")) return "phiêu lưu";
        if (containsAny(message, "quai", "creeper", "zombie", "skeleton", "nguy hiem")) return "nguy hiểm";
        if (containsAny(message, "ca", "an", "do an", "nau")) return "đồ ăn";
        if (containsAny(message, "xay", "nha", "xay dung")) return "xây dựng";
        return "trò chuyện";
    }

    private static boolean addressesBorya(String message) {
        return containsAny(message, "borya", "boria", "bo rya", "bor ya", "боря");
    }
        private static boolean containsAny(String text, String... terms) {
        String padded = " " + text + " ";
        for (String term : terms) {
            if (padded.contains(" " + term + " ")) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
    }
    private static String pick(String... choices) {
        String choice = choices[RANDOM.nextInt(choices.length)];
        if (choices.length > 1 && choice.equals(lastLine)) choice = choices[(RANDOM.nextInt(choices.length - 1) + 1) % choices.length];
        lastLine = choice;
        return choice;
    }
    private static void say(MinecraftClient client, String line) {
        if (client.player != null && line != null && !line.isBlank())
            client.player.sendMessage(Text.literal("§d[Borya] §f" + line), false);
    }
}
