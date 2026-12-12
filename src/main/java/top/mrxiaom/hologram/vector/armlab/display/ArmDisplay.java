package top.mrxiaom.hologram.vector.armlab.display;

import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemCustomModelData;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemModel;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import top.mrxiaom.hologram.vector.armlab.animation.ArmPose;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;
import top.mrxiaom.hologram.vector.displays.hologram.EntityMountAnchor;
import top.mrxiaom.hologram.vector.displays.hologram.HologramAPI;
import top.mrxiaom.hologram.vector.displays.hologram.IEntityIdProvider;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.EntityMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.AbstractDisplayMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.ItemDisplayMeta;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.display.ItemDisplayMeta.DisplayType;
import top.mrxiaom.hologram.vector.displays.libs.entitylib.meta.other.InteractionMeta;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** 仅查看者收到的眼点展示组；调用方只按传入的逻辑部件顺序操作。 */
public final class ArmDisplay {
    public sealed interface Part permits SkinPart, ItemPart {
        ArmPose pose();
        float scale();

        static Part arm(ArmPixels pixels, ArmPose pose, float scale) {
            return new SkinPart(Objects.requireNonNull(pixels), pose, scale);
        }

        static Part item(ItemStack item, ArmPose pose, float scale) {
            return item(item, pose, scale, DisplayType.NONE);
        }

        static Part item(ItemStack item, ArmPose pose, float scale, DisplayType type) {
            return new ItemPart(Objects.requireNonNull(item), pose, scale, Objects.requireNonNull(type));
        }
    }

    private record SkinPart(ArmPixels pixels, ArmPose pose, float scale) implements Part { }
    private record ItemPart(ItemStack item, ArmPose pose, float scale, DisplayType type) implements Part { }
    private record PartIds(int item, Integer sleeve) { }

    private final IEntityIdProvider idProvider;
    private final EntityMountAnchor.EyeHeightFilter eyeHeight = new EntityMountAnchor.EyeHeightFilter();
    private PartIds[] parts;
    private int[] entities;
    private int anchorId;
    private boolean attached;
    private float anchorOffset;

    public ArmDisplay() {
        this(IEntityIdProvider.DEFAULT);
    }

    ArmDisplay(IEntityIdProvider idProvider) {
        this.idProvider = idProvider;
    }

    public static ItemStack modelItem(String modelId) {
        return modelItem(modelId, List.of(), List.of());
    }

    public static ItemStack modelItem(String modelId, List<Integer> colors) {
        return modelItem(modelId, List.of(), colors);
    }

    private static ItemStack modelItem(String modelId, List<Boolean> flags, List<Integer> colors) {
        var builder = ItemStack.builder().type(ItemTypes.PAPER).amount(1)
                .component(ComponentTypes.ITEM_MODEL, new ItemModel(new ResourceLocation(modelId)));
        if (!flags.isEmpty() || !colors.isEmpty()) {
            builder.component(ComponentTypes.CUSTOM_MODEL_DATA_LISTS, new ItemCustomModelData(List.of(), flags, List.of(),
                    colors.stream().map(Color::new).toList()));
        }
        return builder.build();
    }

    private static ItemStack armItem(ArmPixels pixels, boolean rotated) {
        var data = pixels.itemColors(rotated);
        if (data.colors().isEmpty()) return ItemStack.EMPTY;
        return modelItem("vectordisplays:arm_" + pixels.model().suffix(), data.flags(), data.colors());
    }

    public void spawn(Player viewer, List<Part> layout) {
        if (parts != null) throw new IllegalStateException("展示组已经生成");
        if (layout.isEmpty()) throw new IllegalArgumentException("展示布局不能为空");
        for (Part part : layout) {
            Objects.requireNonNull(part.pose());
            if (!Float.isFinite(part.scale()) || part.scale() <= 0) throw new IllegalArgumentException("展示部件缩放无效");
        }
        anchorId = idProvider.nextId(EntityTypes.INTERACTION);
        var ids = new PartIds[layout.size()];
        int extra = (int) layout.stream().filter(SkinPart.class::isInstance).count();
        var children = new int[layout.size() + extra];
        int sleeveIndex = layout.size();
        for (int i = 0; i < layout.size(); i++) {
            children[i] = idProvider.nextId(EntityTypes.ITEM_DISPLAY);
            // 即使当前没画袖层也保留实体，换肤后可以直接显示另半边。
            Integer sleeve = layout.get(i) instanceof SkinPart
                    ? (children[sleeveIndex++] = idProvider.nextId(EntityTypes.ITEM_DISPLAY)) : null;
            ids[i] = new PartIds(children[i], sleeve);
        }
        parts = ids;
        entities = children;
        Location feet = viewer.getLocation();
        double eye = viewer.getEyeHeight();
        double height = viewer.getHeight();
        anchorOffset = eyeHeight.reset((float) eye, (float) height);
        send(viewer, spawnPacket(anchorId, EntityTypes.INTERACTION, feet, height));
        send(viewer, anchorMetadata(anchorId, anchorOffset, true));
        for (int i = 0; i < layout.size(); i++) {
            var part = layout.get(i);
            if (part instanceof SkinPart arm) {
                spawnPart(viewer, ids[i].item(), armItem(arm.pixels(), false), part, DisplayType.NONE, feet, eye);
                spawnPart(viewer, ids[i].sleeve(), armItem(arm.pixels(), true), part, DisplayType.FIXED, feet, eye);
            } else if (part instanceof ItemPart item) {
                spawnPart(viewer, ids[i].item(), item.item(), part, item.type(), feet, eye);
            }
        }
        attached = true;
        HologramAPI.getPassengers().add(viewer, anchorId);
        HologramAPI.getPlayerManager().sendPacketSilently(viewer, new WrapperPlayServerSetPassengers(anchorId, children.clone()));
    }

    private static void spawnPart(Player viewer, int id, ItemStack item, Part part, DisplayType type, Location feet, double eye) {
        send(viewer, spawnPacket(id, EntityTypes.ITEM_DISPLAY, feet, eye));
        var meta = itemMeta(id);
        // 与 Terminal.mountTo 一致：视角旋转由原版客户端决定，不发送服务端 yaw/pitch。
        meta.setBillboardConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
        meta.setBrightnessOverride(0xf000f0);
        meta.setDisplayType(type);
        setScale(meta, part.scale());
        setPose(meta, part.pose());
        meta.setItem(item);
        send(viewer, meta.createPacket());
    }

    private static WrapperPlayServerSpawnEntity spawnPacket(int id, EntityType type, Location feet, double elevation) {
        return new WrapperPlayServerSpawnEntity(id, Optional.of(UUID.randomUUID()), type,
                new Vector3d(feet.getX(), feet.getY() + elevation, feet.getZ()), 0, 0, 0, 0, Optional.empty());
    }

    private static WrapperPlayServerEntityMetadata anchorMetadata(int id, float offset, boolean initial) {
        var meta = (InteractionMeta) EntityMeta.createMeta(id, EntityTypes.INTERACTION);
        if (initial) {
            meta.setInvisible(true);
            meta.setHasNoGravity(true);
            meta.setWidth(0);
            meta.setResponsive(false);
        }
        meta.setHeight(offset);
        return meta.createPacket();
    }

    public void refreshAnchor(Player viewer) {
        if (!attached) return;
        float offset = eyeHeight.tick((float) viewer.getEyeHeight(), (float) viewer.getHeight(), viewer.getPing());
        if (Float.compare(anchorOffset, offset) != 0) {
            send(viewer, anchorMetadata(anchorId, offset, false));
            anchorOffset = offset;
        }
    }

    public void animate(Player viewer, int part, ArmPose.Keyframe frame) {
        animate(viewer, part, frame, 0);
    }

    /** 缩放为 0 时保留现值；有袖层的部件会自动更新两个实体。 */
    public void animate(Player viewer, int part, ArmPose.Keyframe frame, float scale) {
        var ids = parts[part];
        send(viewer, transform(ids.item(), frame, scale));
        if (ids.sleeve() != null) send(viewer, transform(ids.sleeve(), frame, scale));
    }

    private static WrapperPlayServerEntityMetadata transform(int id, ArmPose.Keyframe frame, float scale) {
        var meta = itemMeta(id);
        meta.setInterpolationDelay(0);
        meta.setTransformationInterpolationDuration(frame.ticks());
        if (scale > 0) setScale(meta, scale);
        setPose(meta, frame.pose());
        return meta.createPacket();
    }

    public void recolorArm(Player viewer, int part, ArmPixels pixels) {
        var ids = parts[part];
        if (ids.sleeve() == null) throw new IllegalArgumentException("部件不是手臂：" + part);
        // 只替换物品，保留已有变换与插值。空物品会清掉上一次的袖层。
        sendItem(viewer, ids.item(), armItem(pixels, false));
        sendItem(viewer, ids.sleeve(), armItem(pixels, true));
    }

    public void setItem(Player viewer, int part, ItemStack item) {
        var ids = parts[part];
        if (ids.sleeve() != null) throw new IllegalArgumentException("请使用 recolorArm 更新手臂：" + part);
        sendItem(viewer, ids.item(), Objects.requireNonNull(item));
    }

    private static void sendItem(Player viewer, int id, ItemStack item) {
        var meta = itemMeta(id);
        meta.setItem(item);
        send(viewer, meta.createPacket());
    }

    private static ItemDisplayMeta itemMeta(int id) {
        return (ItemDisplayMeta) EntityMeta.createMeta(id, EntityTypes.ITEM_DISPLAY);
    }

    private static void setPose(ItemDisplayMeta meta, ArmPose pose) {
        meta.setTranslation(pose.translation());
        meta.setLeftRotation(pose.rotation());
    }

    private static void setScale(ItemDisplayMeta meta, float scale) {
        meta.setScale(new Vector3f(scale, scale, scale));
    }

    /** 连接已经退出时不发销毁包，但仍清除 VectorDisplays 的骑乘记录。 */
    public void remove(Player viewer, boolean sendDestroy) {
        if (parts == null) return;
        var children = entities;
        parts = null;
        entities = null;
        try {
            if (attached) {
                attached = false;
                HologramAPI.getPassengers().remove(viewer, anchorId);
            }
        } finally {
            if (sendDestroy) {
                int[] all = java.util.Arrays.copyOf(children, children.length + 1);
                all[children.length] = anchorId;
                send(viewer, new WrapperPlayServerDestroyEntities(all));
            }
        }
    }

    private static void send(Player viewer, PacketWrapper<?> packet) {
        HologramAPI.getPlayerManager().sendPacket(viewer, packet);
    }
}
