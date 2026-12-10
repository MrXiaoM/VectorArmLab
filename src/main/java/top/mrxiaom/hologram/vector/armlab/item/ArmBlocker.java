package top.mrxiaom.hologram.vector.armlab.item;

import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/** 真正可持有的纸张；资源包只把它的两个第一人称变换缩为零。 */
public final class ArmBlocker {
    public static final String MODEL_ID = "vectordisplays:arm_hide_hand";
    public static final String RIFLE_ID = "vectordisplays:arm_rifle_control";
    private static final String RIFLE_COMPONENTS = "minecraft:paper[minecraft:item_model=\"" + RIFLE_ID
            + "\",minecraft:custom_name='M1 风格演示道具',minecraft:max_stack_size=1";
    private static final String LEGACY_CONSUMABLE = RIFLE_COMPONENTS
            + ",minecraft:consumable={consume_seconds:3600.0f,animation:'none',sound:'minecraft:intentionally_empty',has_consume_particles:0b}";
    public static final String LEGACY_RIFLE_ITEM = LEGACY_CONSUMABLE + "]";
    public static final String PREVIOUS_RIFLE_ITEM = LEGACY_CONSUMABLE
            + ",minecraft:use_effects={speed_multiplier:1.0f,can_sprint:1b,interact_vibrations:0b}]";
    public static final String RIFLE_ITEM = RIFLE_COMPONENTS + "]";
    private static final NamespacedKey MODEL = NamespacedKey.fromString(MODEL_ID);
    private static final NamespacedKey RIFLE = NamespacedKey.fromString(RIFLE_ID);
    // 编译使用较旧的 Bukkit API，仅在支持物品模型组件的新版服务端访问它。
    private static final Method GET_MODEL = method(ItemMeta.class, "getItemModel");
    private static final Method SET_MODEL = method(ItemMeta.class, "setItemModel", NamespacedKey.class);
    private static final Method HAS_CONSUMABLE = method(ItemMeta.class, "hasConsumable");
    // Paper 通过 ItemStack 的数据组件 API 暴露它，不在 ItemMeta 上提供 hasConsumable。
    private static final Method GET_DATA_TYPES = method(ItemStack.class, "getDataTypes");
    private static final NamespacedKey CONSUMABLE = NamespacedKey.minecraft("consumable");

    private ArmBlocker() { }

    public static boolean supported() {
        return GET_MODEL != null && SET_MODEL != null;
    }

    public static boolean supportsRifleControl() {
        return supported() && (HAS_CONSUMABLE != null || GET_DATA_TYPES != null);
    }

    public static ItemStack create() {
        var item = new ItemStack(Material.PAPER);
        var meta = item.getItemMeta();
        if (meta == null) throw new IllegalStateException("无法取得纸张的物品元数据");
        meta.setDisplayName("隐手纸张");
        apply(SET_MODEL, meta, MODEL);
        if (!item.setItemMeta(meta)) throw new IllegalStateException("无法设置隐藏手模的物品模型");
        return item;
    }

    public static ItemStack createRifle() {
        // 不进入原版持用态：右键仍可重复发包，按住时也不会屏蔽左键。
        var item = Bukkit.getItemFactory().createItemStack(RIFLE_ITEM);
        if (!isRifleControl(item)) throw new IllegalStateException("服务端没有生成可识别的演示纸张");
        return item;
    }

    public static boolean needsRifleUpgrade(ItemStack item) {
        var factory = Bukkit.getItemFactory();
        return item.isSimilar(factory.createItemStack(PREVIOUS_RIFLE_ITEM))
                || item.isSimilar(factory.createItemStack(LEGACY_RIFLE_ITEM));
    }

    public static boolean matches(ItemStack item) {
        return matches(item, MODEL);
    }

    public static boolean matchesRifle(ItemStack item) {
        return matches(item, RIFLE);
    }

    public static boolean isRifleControl(ItemStack item) {
        var meta = find(item, RIFLE);
        if (meta == null) return false;
        if (HAS_CONSUMABLE != null) return Boolean.FALSE.equals(apply(HAS_CONSUMABLE, meta));
        if (GET_DATA_TYPES == null || !(apply(GET_DATA_TYPES, item) instanceof Set<?> types)) return false;
        for (Object type : types) {
            if (!(type instanceof Keyed keyed) || CONSUMABLE.equals(keyed.getKey())) return false;
        }
        return true;
    }

    public static void give(Player player, boolean rifle, Logger logger) {
        var inventory = player.getInventory();
        var contents = inventory.getStorageContents();
        int free = -1;
        for (int i = 0; i < contents.length; i++) {
            var item = contents[i];
            if (rifle ? matchesRifle(item) : matches(item)) {
                try {
                    if (!rifle || isRifleControl(item)) {
                        player.sendMessage("背包中已有对应的道具，把它拿在主手即可。");
                    } else if (needsRifleUpgrade(item)) {
                        var updated = createRifle();
                        updated.setAmount(item.getAmount());
                        inventory.setItem(i, updated);
                        player.sendMessage("已更新旧版演示道具，按住瞄准时也可按左键演示。");
                    } else {
                        // 定制的可持用道具不能作为控制器，但不覆盖它；尝试向空格发放新版纸张。
                        continue;
                    }
                } catch (RuntimeException e) {
                    player.sendMessage("无法更新演示道具，请检查服务端日志。");
                    logger.log(Level.WARNING, "更新手臂实验道具失败", e);
                }
                return;
            }
            if (free < 0 && (item == null || item.getType().isAir())) free = i;
        }
        if (free < 0) {
            player.sendMessage("背包已满，未发放道具。");
            return;
        }
        try {
            inventory.setItem(free, rifle ? createRifle() : create());
            player.sendMessage(rifle ? "已发放演示道具。拿到主手、清空副手即可自动展示。"
                    : "已发放隐手纸张。拿到主手、清空副手后，用 /varm show 显示手臂。");
        } catch (RuntimeException e) {
            player.sendMessage("无法创建道具，请检查服务端日志。");
            logger.log(Level.WARNING, "创建手臂实验道具失败", e);
        }
    }

    private static boolean matches(ItemStack item, NamespacedKey model) {
        return find(item, model) != null;
    }

    private static ItemMeta find(ItemStack item, NamespacedKey model) {
        if (item == null || item.getType() != Material.PAPER || item.getAmount() <= 0 || !item.hasItemMeta()) return null;
        var meta = item.getItemMeta();
        return meta != null && model.equals(apply(GET_MODEL, meta)) ? meta : null;
    }

    private static Method method(Class<?> owner, String name, Class<?>... args) {
        try {
            return owner.getMethod(name, args);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Object apply(Method method, Object receiver, Object... args) {
        if (method == null) throw new IllegalStateException("服务端 Bukkit API 不支持所需的物品组件");
        try {
            return method.invoke(receiver, args);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("无法访问物品组件：" + method.getName(), e);
        }
    }
}
