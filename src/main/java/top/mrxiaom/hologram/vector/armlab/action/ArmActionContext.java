package top.mrxiaom.hologram.vector.armlab.action;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels.Side;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

/** 创建动作时的快照。display 由会话管理眼锚和清理，动作只操作逻辑部件。 */
public record ArmActionContext(Player player, ItemStack heldItem, Side side, ArmSkin skin,
                               ArmDisplay display, boolean automatic) {
    public ArmActionContext { heldItem = heldItem.clone(); }

    @Override public ItemStack heldItem() { return heldItem.clone(); }

    public Side opposite() { return side == Side.RIGHT ? Side.LEFT : Side.RIGHT; }
}
