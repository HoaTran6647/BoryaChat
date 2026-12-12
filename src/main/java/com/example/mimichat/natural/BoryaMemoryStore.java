package com.example.mimichat.natural;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Local persistent memory. It stores only gameplay/conversation facts on this device. */
final class BoryaMemoryStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("mimichat-borya-memory.json");
    private static JsonObject data;

    private BoryaMemoryStore() {}

    static synchronized void load() {
        if (data != null) return;
        try {
            if (Files.exists(FILE)) {
                JsonObject loaded = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
                data = loaded;
            }
        } catch (Exception ex) {
            try {
                if (Files.exists(FILE)) Files.copy(FILE, FILE.resolveSibling("mimichat-borya-memory-corrupt.json"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) { }
            data = null;
        }
        if (data == null) data = new JsonObject();
        defaults();
        save();
    }

    private static void defaults() {
        put("playerName", ""); put("relationship", 0); put("trust", 0);
        put("conversations", 0); put("jokes", 0); put("rescues", 0);
        put("sharedAdventures", 0); put("daysTogether", 0); put("lastDay", -1);
        put("lastDimension", ""); put("favoriteTopic", ""); put("lastMemory", "");
        put("mood", "vui vẻ");
        if (!data.has("memories") || !data.get("memories").isJsonArray()) data.add("memories", new JsonArray());
    }

    private static void put(String key, String value) { if (!data.has(key)) data.addProperty(key, value); }
    private static void put(String key, Number value) { if (!data.has(key)) data.addProperty(key, value); }
    static synchronized String playerName() { load(); return str("playerName"); }
    static synchronized int relationship() { load(); return num("relationship"); }
    static synchronized int conversations() { load(); return num("conversations"); }
    static synchronized int rescues() { load(); return num("rescues"); }
    static synchronized String favoriteTopic() { load(); return str("favoriteTopic"); }
    static synchronized String lastMemory() { load(); return str("lastMemory"); }
    static synchronized String mood() { load(); return str("mood"); }

    private static String str(String key) { try { return data.get(key).getAsString(); } catch (Exception ex) { return ""; } }
    private static int num(String key) { try { return data.get(key).getAsInt(); } catch (Exception ex) { return 0; } }

    static synchronized void setPlayerName(String name) { load(); if (!str("playerName").equals(name)) { data.addProperty("playerName", name); save(); } }
    static synchronized void conversation(String topic) {
        load(); data.addProperty("conversations", conversations() + 1);
        data.addProperty("relationship", clamp(relationship() + 1, 0, 100));
        if (topic != null && !topic.isBlank()) data.addProperty("favoriteTopic", topic);
        save();
    }
    static synchronized void joke() { load(); data.addProperty("jokes", num("jokes") + 1); save(); }
    static synchronized void trust(int amount, String memory) {
        load(); data.addProperty("trust", clamp(num("trust") + amount, 0, 100));
        data.addProperty("relationship", clamp(relationship() + Math.max(0, amount), 0, 100));
        if (memory != null && !memory.isBlank()) remember(memory);
        save();
    }
    static synchronized void mood(String value) { load(); data.addProperty("mood", value); save(); }

    static synchronized void remember(String memory) {
        load(); if (memory == null || memory.isBlank()) return;
        data.addProperty("lastMemory", memory);
        JsonArray memories = data.getAsJsonArray("memories");
        String normalized = normalizeForSearch(memory);
        if (!memories.isEmpty()) {
            try {
                JsonObject latest = memories.get(memories.size() - 1).getAsJsonObject();
                String previous = normalizeForSearch(latest.get("text").getAsString());
                long previousTime = latest.has("time") ? latest.get("time").getAsLong() : 0L;
                if (normalized.equals(previous) && System.currentTimeMillis() - previousTime < 30L * 60L * 1000L) {
                    data.addProperty("lastMemory", memory);
                    return;
                }
            } catch (Exception ignored) { }
        }
        JsonObject item = new JsonObject();
        item.addProperty("time", System.currentTimeMillis());
        item.addProperty("text", memory);
        memories.add(item);
        while (memories.size() > 30) memories.remove(0);
        save();
    }

    static synchronized String memorySummary() {
        load(); JsonArray memories = data.getAsJsonArray("memories");
        if (memories.isEmpty()) return "Ký ức của chúng ta vẫn đang được viết. Hãy cùng đi thêm vài chuyến phiêu lưu nhé!";
        StringBuilder out = new StringBuilder("Tôi còn nhớ vài chuyện: ");
        int start = Math.max(0, memories.size() - 3);
        for (int i = start; i < memories.size(); i++) {
            if (i > start) out.append("; ");
            try { out.append(memories.get(i).getAsJsonObject().get("text").getAsString()); }
            catch (Exception ignored) { }
        }
        return out.toString();
    }

    /** Finds the newest saved memory related to the current topic or message. */
    static synchronized String recall(String message, String topic) {
        load();
        JsonArray memories = data.getAsJsonArray("memories");
        String normalizedMessage = normalizeForSearch(message);
        String normalizedTopic = normalizeForSearch(topic);
        for (int i = memories.size() - 1; i >= 0; i--) {
            try {
                String memory = memories.get(i).getAsJsonObject().get("text").getAsString();
                String normalizedMemory = normalizeForSearch(memory);
                if ((!normalizedTopic.isBlank() && normalizedMemory.contains(normalizedTopic))
                        || sharesKeyword(normalizedMessage, normalizedMemory)) return memory;
            } catch (Exception ignored) { }
        }
        return "";
    }

    private static String normalizeForSearch(String value) {
        if (value == null) return "";
        return java.text.Normalizer.normalize(value.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static boolean sharesKeyword(String first, String second) {
        if (first.isBlank() || second.isBlank()) return false;
        for (String word : first.split(" ")) {
            if (word.length() >= 4 && second.contains(word)) return true;
        }
        return false;
    }

    static synchronized void adventure(String dimension, long day) {
        load();
        boolean changed = false;
        String old = str("lastDimension");
        if (!old.equals(dimension)) {
            if (!old.isBlank()) {
                data.addProperty("sharedAdventures", num("sharedAdventures") + 1);
                remember("Chúng ta đã cùng nhau đến " + dimension + ".");
                data.addProperty("trust", clamp(num("trust") + 1, 0, 100));
            }
            data.addProperty("lastDimension", dimension);
            changed = true;
        }
        if (data.get("lastDay").getAsLong() != day) {
            if (data.get("lastDay").getAsLong() >= 0) data.addProperty("daysTogether", num("daysTogether") + 1);
            data.addProperty("lastDay", day);
            changed = true;
        }
        if (changed) save();
    }

    static synchronized void rescue(String memory) {
        load(); data.addProperty("rescues", rescues() + 1);
        trust(2, memory);
    }

    static synchronized String relationshipDescription() {
        int score = relationship();
        if (score >= 70) return "bạn đồng hành tri kỷ";
        if (score >= 40) return "bạn thân thiết";
        if (score >= 15) return "người bạn đáng tin";
        if (score >= 5) return "người đồng hành quen thuộc";
        return "người bạn mới";
    }

    static synchronized void save() {
        if (data == null) return;
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(data), StandardCharsets.UTF_8);
            try { Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (IOException ignored) { Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException ignored) { }
    }
    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
 
