package top.mrxiaom.hologram.vector.armlab.item;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.logging.Level;
import java.util.logging.Logger;

/** 真正可持有的纸张；资源包只把它的两个第一人称变换缩为零。 */
public final class ArmBlocker {
    public static final String MODEL_ID = "vectordisplays:arm_hide_hand";
    private static final NamespacedKey MODEL = NamespacedKey.fromString(MODEL_ID);
    // 编译使用较旧的 Bukkit API，仅在支持物品模型组件的新版服务端访问它。
    private static final Method GET_MODEL = method(ItemMeta.class, "getItemModel");
    private static final Method SET_MODEL = method(ItemMeta.class, "setItemModel", NamespacedKey.class);
    private ArmBlocker() { }

    public static boolean supported() {
        return GET_MODEL != null && SET_MODEL != null;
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


    public static boolean matches(ItemStack item) {
        return find(item, MODEL) != null;
    }

    public static void give(Player player, Logger logger) {
        var inventory = player.getInventory();
        for (var item : inventory.getStorageContents()) {
            if (matches(item)) {
                player.sendMessage("背包中已有对应的道具，把它拿在主手即可。");
                return;
            }
        }
        int slot = inventory.firstEmpty();
        if (slot < 0 || slot >= inventory.getStorageContents().length) {
            player.sendMessage("背包已满，未发放道具。");
            return;
        }
        try {
            inventory.setItem(slot, create());
            player.sendMessage("已发放隐手纸张。拿到主手、清空副手后，用 /varm show 显示手臂。");
        } catch (RuntimeException e) {
            player.sendMessage("无法创建道具，请检查服务端日志。");
            logger.log(Level.WARNING, "创建手臂实验道具失败", e);
        }
    }

    static ItemMeta find(ItemStack item, NamespacedKey model) {
        if (item == null || item.getType() != Material.PAPER || item.getAmount() <= 0 || !item.hasItemMeta()) return null;
        var meta = item.getItemMeta();
        return meta != null && model.equals(apply(GET_MODEL, meta)) ? meta : null;
    }

    static Method method(Class<?> owner, String name, Class<?>... args) {
        try {
            return owner.getMethod(name, args);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    static Object apply(Method method, Object receiver, Object... args) {
        if (method == null) throw new IllegalStateException("服务端 Bukkit API 不支持所需的物品组件");
        try {
            return method.invoke(receiver, args);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("无法访问物品组件：" + method.getName(), e);
        }
    }
}
