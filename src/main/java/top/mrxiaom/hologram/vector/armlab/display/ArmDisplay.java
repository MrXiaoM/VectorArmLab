package top.mrxiaom.hologram.vector.armlab.display;

import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemCustomModelData;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemModel;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.EntityMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.AbstractDisplayMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.ItemDisplayMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.ItemDisplayMeta.DisplayType;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.other.InteractionMeta;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import top.mrxiaom.hologram.vector.displays.hologram.EntityMountAnchor;
import top.mrxiaom.hologram.vector.displays.hologram.HologramAPI;
import top.mrxiaom.hologram.vector.displays.hologram.IEntityIdProvider;
import top.mrxiaom.hologram.vector.armlab.animation.ArmPose;
import top.mrxiaom.hologram.vector.armlab.animation.RiflePose;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 仅查看者收到的「玩家 → 交互锚点 → 物品展示」骑乘链。 */
public final class ArmDisplay {
    // 先放主臂（双手模式还包括副臂、道具和弹匣），最后放各臂的旋转半壳。
    private final int[] ids;
    private final int armCount;
    private final int anchorId;
    private final EntityMountAnchor.EyeHeightFilter eyeHeight = new EntityMountAnchor.EyeHeightFilter();
    private boolean attached;
    private float anchorOffset;

    public ArmDisplay(boolean rifle) {
        this(rifle, IEntityIdProvider.DEFAULT);
    }

    ArmDisplay(boolean rifle, IEntityIdProvider idProvider) {
        armCount = rifle ? 2 : 1;
        anchorId = idProvider.nextId(EntityTypes.INTERACTION);
        ids = new int[rifle ? 6 : 2];
        Arrays.setAll(ids, i -> idProvider.nextId(EntityTypes.ITEM_DISPLAY));
    }

    private record Part(ItemStack item, ArmPose pose, float scale, DisplayType displayType) {
        private Part(ItemStack item, ArmPose pose, float scale) {
            this(item, pose, scale, DisplayType.NONE);
        }
    }

    static ItemStack item(ArmPixels pixels, boolean rotated) {
        var data = pixels.itemColors(rotated);
        if (data.colors().isEmpty()) return ItemStack.EMPTY;
        return ItemStack.builder().type(ItemTypes.PAPER).amount(1)
                .component(ComponentTypes.ITEM_MODEL, new ItemModel(new ResourceLocation("vectordisplays:arm_" + pixels.model().suffix())))
                .component(ComponentTypes.CUSTOM_MODEL_DATA_LISTS, new ItemCustomModelData(List.of(), data.flags(), List.of(),
                        data.colors().stream().map(Color::new).toList()))
                .build();
    }

    static ItemStack prop(String model) {
        return ItemStack.builder().type(ItemTypes.PAPER).amount(1)
                .component(ComponentTypes.ITEM_MODEL, new ItemModel(new ResourceLocation("vectordisplays:" + model)))
                .build();
    }

    static WrapperPlayServerEntityMetadata appearance(int id, ItemStack item, ArmPose initialPose, float scale, DisplayType displayType) {
        ItemDisplayMeta meta = (ItemDisplayMeta) EntityMeta.createMeta(id, EntityTypes.ITEM_DISPLAY);
        if (initialPose != null) {
            // 与 Terminal.mountTo 一致：视角旋转由原版客户端决定，不发送服务端 yaw/pitch。
            meta.setBillboardConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setBrightnessOverride(0xf000f0);
            meta.setDisplayType(displayType);
            meta.setScale(new Vector3f(scale, scale, scale));
            setPose(meta, initialPose);
        }
        meta.setItem(item);
        return meta.createPacket();
    }

    static WrapperPlayServerEntityMetadata transform(int id, ArmPose.Keyframe frame, float scale) {
        ItemDisplayMeta meta = (ItemDisplayMeta) EntityMeta.createMeta(id, EntityTypes.ITEM_DISPLAY);
        meta.setInterpolationDelay(0);
        meta.setTransformationInterpolationDuration(frame.ticks());
        if (scale > 0) meta.setScale(new Vector3f(scale, scale, scale));
        setPose(meta, frame.pose());
        return meta.createPacket();
    }

    private static void setPose(ItemDisplayMeta meta, ArmPose pose) {
        meta.setTranslation(pose.translation());
        meta.setLeftRotation(pose.rotation());
    }

    static WrapperPlayServerEntityMetadata anchorMetadata(int id, float offset, boolean initial) {
        InteractionMeta meta = (InteractionMeta) EntityMeta.createMeta(id, EntityTypes.INTERACTION);
        if (initial) {
            meta.setInvisible(true);
            meta.setHasNoGravity(true);
            meta.setWidth(0);
            meta.setResponsive(false);
        }
        meta.setHeight(offset);
        return meta.createPacket();
    }

    public void spawn(Player viewer, ArmPixels pixels, ArmPixels.Side side) {
        var pose = ArmPose.idle(side);
        spawnParts(viewer, List.of(new Part(item(pixels, false), pose, ArmPose.SCALE),
                new Part(item(pixels, true), pose, ArmPose.SCALE, DisplayType.FIXED)));
    }

    public void spawnRifle(Player viewer, ArmPixels primary, ArmPixels support, RiflePose pose) {
        spawnParts(viewer, List.of(new Part(item(primary, false), pose.primary(), pose.armScale()),
                new Part(item(support, false), pose.support(), pose.armScale()),
                new Part(prop("arm_rifle_body"), pose.body(), pose.propScale()),
                new Part(prop("arm_rifle_mag"), pose.magazine(), pose.propScale()),
                new Part(item(primary, true), pose.primary(), pose.armScale(), DisplayType.FIXED),
                new Part(item(support, true), pose.support(), pose.armScale(), DisplayType.FIXED)));
    }

    private void spawnParts(Player viewer, List<Part> parts) {
        if (parts.size() != ids.length) throw new IllegalArgumentException("展示实体数量与道具不符");
        Location feet = viewer.getLocation();
        anchorOffset = eyeHeight.reset((float) viewer.getEyeHeight(), (float) viewer.getHeight());
        send(viewer, spawnPacket(anchorId, EntityTypes.INTERACTION, feet, viewer.getHeight()));
        send(viewer, anchorMetadata(anchorId, anchorOffset, true));
        for (int i = 0; i < ids.length; i++) {
            Part part = parts.get(i);
            send(viewer, spawnPacket(ids[i], EntityTypes.ITEM_DISPLAY, feet, viewer.getEyeHeight()));
            send(viewer, appearance(ids[i], part.item(), part.pose(), part.scale(), part.displayType()));
        }
        attached = true;
        HologramAPI.getPassengers().add(viewer, anchorId);
        HologramAPI.getPlayerManager().sendPacketSilently(viewer, new WrapperPlayServerSetPassengers(anchorId, ids.clone()));
    }

    private static WrapperPlayServerSpawnEntity spawnPacket(int id, EntityType type, Location feet, double elevation) {
        return new WrapperPlayServerSpawnEntity(id, Optional.of(UUID.randomUUID()), type,
                new Vector3d(feet.getX(), feet.getY() + elevation, feet.getZ()), 0, 0, 0, 0, Optional.empty());
    }

    public void refreshAnchor(Player viewer) {
        float offset = eyeHeight.tick((float) viewer.getEyeHeight(), (float) viewer.getHeight(), viewer.getPing());
        if (Float.compare(anchorOffset, offset) != 0) {
            send(viewer, anchorMetadata(anchorId, offset, false));
            anchorOffset = offset;
        }
    }

    private int rotatedId(int arm) {
        return ids[ids.length - armCount + arm];
    }

    private void animateArm(Player viewer, int arm, ArmPose.Keyframe frame, float scale) {
        // FIXED 在模型内绕中心翻转；两半的实体变换始终一致，空半壳也保持插值供换肤使用。
        send(viewer, transform(ids[arm], frame, scale));
        send(viewer, transform(rotatedId(arm), frame, scale));
    }

    public void animate(Player viewer, ArmPose.Keyframe frame) {
        animateArm(viewer, 0, frame, 0);
    }

    public void animateRifle(Player viewer, RiflePose.Keyframe frame) {
        var pose = frame.pose();
        int ticks = frame.ticks();
        animateArm(viewer, 0, new ArmPose.Keyframe(pose.primary(), ticks), pose.armScale());
        animateArm(viewer, 1, new ArmPose.Keyframe(pose.support(), ticks), pose.armScale());
        send(viewer, transform(ids[2], new ArmPose.Keyframe(pose.body(), ticks), pose.propScale()));
        send(viewer, transform(ids[3], new ArmPose.Keyframe(pose.magazine(), ticks), pose.propScale()));
    }

    public void recolor(Player viewer, ArmPixels pixels) {
        recolor(viewer, 0, pixels);
    }

    public void recolor(Player viewer, int part, ArmPixels pixels) {
        // 只替换物品；保留已有姿势、插值和展示模式。空物品会清掉上一个袖层。
        send(viewer, appearance(ids[part], item(pixels, false), null, 0, DisplayType.NONE));
        send(viewer, appearance(rotatedId(part), item(pixels, true), null, 0, DisplayType.FIXED));
    }

    public void remove(Player viewer, boolean sendDestroy) {
        try {
            if (attached) {
                attached = false;
                HologramAPI.getPassengers().remove(viewer, anchorId);
            }
        } finally {
            if (sendDestroy) {
                int[] all = Arrays.copyOf(ids, ids.length + 1);
                all[ids.length] = anchorId;
                send(viewer, new WrapperPlayServerDestroyEntities(all));
            }
        }
    }

    private static void send(Player viewer, PacketWrapper<?> packet) {
        HologramAPI.getPlayerManager().sendPacket(viewer, packet);
    }
}
