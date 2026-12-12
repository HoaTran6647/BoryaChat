package com.example.mimichat;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.*;
import net.minecraft.util.Hand;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class BoryaConditionChecker {
    public static String checkActionCondition(Entity buddy, String action) {
        if (!(buddy instanceof LivingEntity living)) return null;
        if (living.getHealth() < living.getMaxHealth() * 0.35f)
            return "Mình đang bị thương nặng quá, bạn hồi máu cho mình trước rồi mình mới làm việc được!";
        if (!"stay".equals(action) && checkFlag(buddy, "fear", "afraid", "hide", "panic", "flee"))
            return "Ngoài kia tối với nhiều quái nguy hiểm lắm, mình đang sợ nên chưa dám đi đâu!";
        int hunger = readNumber(buddy, "hunger", "food");
        if (hunger >= 0 && hunger <= 4)
            return "Bụng mình đói meo rồi, cho mình ăn chút gì lấy sức trước đã nhé!";
        int energy = readNumber(buddy, "energy", "stamina");
        if (energy >= 0 && energy <= 15)
            return "Mình hết sức rồi, mệt lử rồi, cho mình nghỉ ngơi chút đi mà!";

        return switch (action) {
            case "food", "guard" -> {
                if (!hasTool(living, buddy, "weapon"))
                    yield "Mình chưa có vũ khí nào cả! Bạn nhớ mở khóa nhánh Chiến đấu (Бой - phím K) rồi đưa kiếm hoặc rìu cho mình nhé!";
                if ("food".equals(action) && isInvFull(buddy))
                    yield "Túi đồ của mình đầy cứng rồi, không nhét thêm thịt được nữa. Bạn dọn bớt giúp mình nha!";
                yield null;
            }
            case "mine" -> {
                if (!hasHome(buddy))
                    yield "Mình chưa có nhà mà! Bạn xây nhà và đặt giường xong rồi mình mới xuống hầm đào mỏ cùng bạn được.";
                if (!hasTool(living, buddy, "pickaxe"))
                    yield "Mình chưa có cúp đào đá! Bạn nhớ mở khóa nhánh Khai mỏ (Шахта - phím K) rồi đưa cúp cho mình nhé!";
                if (isInvFull(buddy))
                    yield "Túi đồ của mình chật cứng rồi, không chứa thêm quặng được nữa đâu!";
                yield null;
            }
                        case "wood" -> {
                // An axe improves wood gathering, but the original dialogue path allows assistance without one.
                if (isInvFull(buddy))
                    yield "Túi đồ của mình đầy rồi, bạn lấy bớt đồ ra rồi mình đi chặt gỗ tiếp cho!";
                yield null;
                        }
                
            case "fish" -> {
                if (!hasTool(living, buddy, "rod"))
                    yield "Mình chưa có cần câu cá! Bạn nhớ mở khóa kỹ năng Câu cá trong bảng Borya (Боря - phím K) rồi đưa cần câu cho mình nhé!";
                yield null;
            }
            case "farm" -> {
                if (!hasTool(living, buddy, "hoe"))
                    yield "Mình chưa có cuốc làm ruộng! Bạn nhớ mở khóa nhánh Trồng trọt (Садовничество - phím K) rồi đưa cuốc cho mình nhé!";
                yield null;
            }
            case "breed" -> {
                if (!hasTool(living, buddy, "feed"))
                    yield "Mình chưa có thức ăn cho vật nuôi! Bạn nhớ mở khóa nhánh Chăn nuôi (Животноводство - phím K) rồi đưa lúa mì hoặc cà rốt cho mình nhé!";
                yield null;
            }
            case "build" -> {
                if (!hasTool(living, buddy, "blocks"))
                    yield "Mình chưa có vật liệu xây dựng! Bạn nhớ mở khóa nhánh Xây dựng (Строительство - phím K) rồi đưa gỗ hoặc đá khối cho mình nhé!";
                yield null;
            }
            case "cook" -> {
                if (!hasTool(living, buddy, "raw_food"))
                    yield "Trong túi mình chưa có thịt sống hay cá sống để nướng! Bạn đưa cho mình ít đồ tươi sống trước nhé!";
                yield null;
            }
            default -> null;
        };
    }

    public static boolean hasAxe(Entity buddy) {
        return (buddy instanceof LivingEntity living) && hasTool(living, buddy, "axe");
    }

    private static boolean checkFlag(Entity b, String... kws) {
        try {
            for (Field f : b.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                String n = f.getName().toLowerCase();
                Object v = f.get(b);
                if (v instanceof Boolean bool && bool) for (String k : kws) if (n.contains(k)) return true;
                if (v != null && (n.contains("task") || n.contains("state") || n.contains("action")))
                    for (String k : kws) if (v.toString().toLowerCase().contains(k)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static int readNumber(Entity b, String... kws) {
        try {
            for (Method m : b.getClass().getMethods())
                if (m.getParameterCount() == 0 && (Number.class.isAssignableFrom(m.getReturnType()) || m.getReturnType().isPrimitive() && m.getReturnType() != boolean.class && m.getReturnType() != char.class && m.getReturnType() != void.class))
                    for (String k : kws) if (m.getName().toLowerCase().contains(k)) return ((Number) m.invoke(b)).intValue();
            for (Field f : b.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                for (String k : kws) if (f.getName().toLowerCase().contains(k) && f.get(b) instanceof Number num) return num.intValue();
            }
        } catch (Exception ignored) {}
        return -1;
    }

    private static boolean hasHome(Entity b) {
        try {
            for (Field f : b.getClass().getDeclaredFields()) {
                if (f.getName().toLowerCase().contains("home")) {
                    f.setAccessible(true);
                    Object v = f.get(b);
                    if (v instanceof Boolean bool) return bool;
                    return v != null && !v.toString().equals("Optional.empty");
                }
            }
        } catch (Exception ignored) {}
        return true;
    }

    private static boolean hasTool(LivingEntity l, Entity b, String type) {
        if (match(l.getStackInHand(Hand.MAIN_HAND), type) || match(l.getStackInHand(Hand.OFF_HAND), type)) return true;
        Inventory inv = getInv(b);
        if (inv == null) return false;
        if (inv.isEmpty()) return false;
        for (int i = 0; i < inv.size(); i++) if (match(inv.getStack(i), type)) return true;
        return false;
    }

    private static boolean isInvFull(Entity b) {
        Inventory inv = getInv(b);
        if (inv == null) return false;
        for (int i = 0; i < inv.size(); i++) if (inv.getStack(i).isEmpty()) return false;
        return true;
    }

    private static Inventory getInv(Entity b) {
        try {
            for (Field f : b.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                if (f.get(b) instanceof Inventory inv) return inv;
            }
            for (Method m : b.getClass().getMethods())
                if (m.getParameterCount() == 0 && Inventory.class.isAssignableFrom(m.getReturnType())) return (Inventory) m.invoke(b);
        } catch (Exception ignored) {}
        return null;
    }

    private static boolean match(ItemStack s, String type) {
        if (s == null || s.isEmpty()) return false;
        Item i = s.getItem();
        return switch (type) {
            case "weapon" -> i instanceof SwordItem || i instanceof AxeItem || i instanceof BowItem || i instanceof CrossbowItem || i instanceof TridentItem;
            case "pickaxe" -> i instanceof PickaxeItem;
            case "axe" -> i instanceof AxeItem;
            case "rod" -> i instanceof FishingRodItem;
            case "hoe" -> i instanceof HoeItem;
            case "feed" -> i == Items.WHEAT || i == Items.CARROT || i == Items.POTATO || i == Items.BEETROOT || i == Items.WHEAT_SEEDS || i == Items.GOLDEN_CARROT;
            case "blocks" -> i instanceof BlockItem;
            case "raw_food" -> i == Items.BEEF || i == Items.PORKCHOP || i == Items.CHICKEN || i == Items.MUTTON || i == Items.RABBIT || i == Items.COD || i == Items.SALMON || i == Items.POTATO;
            default -> false;
        };
    }
}
