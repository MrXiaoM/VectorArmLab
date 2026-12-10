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
    private final int[] ids;
    private final int anchorId = IEntityIdProvider.DEFAULT.nextId(EntityTypes.INTERACTION);
    private final EntityMountAnchor.EyeHeightFilter eyeHeight = new EntityMountAnchor.EyeHeightFilter();
    private boolean attached;
    private float anchorOffset;

    ArmDisplay() {
        this(false);
    }

    public ArmDisplay(boolean rifle) {
        ids = new int[rifle ? 4 : 1];
        Arrays.setAll(ids, i -> IEntityIdProvider.DEFAULT.nextId(EntityTypes.ITEM_DISPLAY));
    }

    private record Part(ItemStack item, ArmPose pose, float scale) { }

    public static ItemStack item(ArmPixels pixels) {
        return ItemStack.builder().type(ItemTypes.PAPER).amount(1)
                .component(ComponentTypes.ITEM_MODEL, new ItemModel(new ResourceLocation("vectordisplays:arm_" + pixels.model().suffix())))
                .component(ComponentTypes.CUSTOM_MODEL_DATA_LISTS, new ItemCustomModelData(List.of(), List.of(), List.of(),
                        pixels.colors().stream().map(Color::new).toList()))
                .build();
    }

    static ItemStack prop(String model) {
        return ItemStack.builder().type(ItemTypes.PAPER).amount(1)
                .component(ComponentTypes.ITEM_MODEL, new ItemModel(new ResourceLocation("vectordisplays:" + model)))
                .build();
    }

    static WrapperPlayServerEntityMetadata appearance(int id, ArmPixels pixels, ArmPose initialPose) {
        return appearance(id, item(pixels), initialPose, ArmPose.SCALE);
    }

    static WrapperPlayServerEntityMetadata appearance(int id, ItemStack item, ArmPose initialPose, float scale) {
        ItemDisplayMeta meta = (ItemDisplayMeta) EntityMeta.createMeta(id, EntityTypes.ITEM_DISPLAY);
        if (initialPose != null) {
            // 与 Terminal.mountTo 一致：视角旋转由原版客户端决定，不发送服务端 yaw/pitch。
            meta.setBillboardConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setBrightnessOverride(0xf000f0);
            meta.setScale(new Vector3f(scale, scale, scale));
            setPose(meta, initialPose);
        }
        meta.setItem(item);
        return meta.createPacket();
    }

    static WrapperPlayServerEntityMetadata transform(int id, ArmPose.Keyframe frame) {
        return transform(id, frame, 0);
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
        spawnParts(viewer, List.of(new Part(item(pixels), ArmPose.idle(side), ArmPose.SCALE)));
    }

    public void spawnRifle(Player viewer, ArmPixels primary, ArmPixels support, RiflePose pose) {
        spawnParts(viewer, List.of(new Part(item(primary), pose.primary(), pose.armScale()),
                new Part(item(support), pose.support(), pose.armScale()),
                new Part(prop("arm_rifle_body"), pose.body(), pose.propScale()),
                new Part(prop("arm_rifle_mag"), pose.magazine(), pose.propScale())));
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
            send(viewer, appearance(ids[i], part.item(), part.pose(), part.scale()));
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

    public void animate(Player viewer, ArmPose.Keyframe frame) {
        send(viewer, transform(ids[0], frame));
    }

    public void animateRifle(Player viewer, RiflePose.Keyframe frame) {
        var pose = frame.pose();
        var parts = List.of(pose.primary(), pose.support(), pose.body(), pose.magazine());
        for (int i = 0; i < ids.length; i++) {
            send(viewer, transform(ids[i], new ArmPose.Keyframe(parts.get(i), frame.ticks()),
                    i < 2 ? pose.armScale() : pose.propScale()));
        }
    }

    public void recolor(Player viewer, ArmPixels pixels) {
        recolor(viewer, 0, pixels);
    }

    public void recolor(Player viewer, int part, ArmPixels pixels) {
        send(viewer, appearance(ids[part], pixels, null));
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
