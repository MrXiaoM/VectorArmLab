package top.mrxiaom.hologram.vector.armlab.display;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import org.bukkit.entity.Player;
import top.mrxiaom.hologram.vector.displays.hologram.HologramAPI;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 仅修改当前连接上计算动态 FOV 的分母；不修改玩家能力、属性或药水效果。 */
public final class RifleZoom extends PacketListenerAbstract {
    static final float WALK_REFERENCE_FACTOR = 1.80f;

    private final Map<User, State> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public RifleZoom() {
        super(PacketListenerPriority.HIGHEST);
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public User enter(Player player) {
        var user = HologramAPI.getPlayerManager().getUser(player);
        if (closed || user == null || user.getChannel() == null) return null;
        update(user, connections.computeIfAbsent(user, ignored -> new State()), true, true);
        return user;
    }

    public void leave(User user, boolean connected) {
        var state = connections.get(user);
        if (state != null) update(user, state, false, connected);
    }

    private void update(User user, State state, boolean aiming, boolean send) {
        var channel = user.getChannel();
        // 与真实能力包共用连接的事件循环，避免切换与服务端同步交错时恢复过时值。
        ChannelHelper.runInEventLoop(channel, () -> {
            if (!ChannelHelper.isOpen(channel) || (aiming && closed) || state.aiming == aiming) return;
            state.aiming = aiming;
            // 热加载后尚未看到真实能力包，就等下一次同步；不猜测其他能力字段。
            if (send && state.baseline != null && state.baseline.canZoom()) {
                // 自己的包不经过监听器，不会覆盖真实基线或重复乘以倍率。
                user.sendPacketSilently(state.baseline.packet(aiming));
            }
        });
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (closed || event.isCancelled() || event.getPacketType() != PacketType.Play.Server.PLAYER_ABILITIES) return;
        var user = event.getUser();
        if (user == null) return;
        var state = connections.computeIfAbsent(user, ignored -> new State());
        var packet = new WrapperPlayServerPlayerAbilities(event);
        state.baseline = Abilities.read(packet);
        if (state.aiming && state.baseline.canZoom()) {
            packet.setFOVModifier(state.baseline.walkSpeed * WALK_REFERENCE_FACTOR);
            event.markForReEncode(true);
        }
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        connections.remove(event.getUser());
    }

    public void close() {
        closed = true;
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        connections.clear();
    }

    // 除映射的创建和清理外，只在对应连接的事件循环内访问这些字段。
    private static final class State {
        Abilities baseline;
        boolean aiming;
    }

    private record Abilities(boolean invulnerable, boolean flying, boolean mayFly, boolean creative,
                             float flySpeed, float walkSpeed) {
        static Abilities read(WrapperPlayServerPlayerAbilities packet) {
            return new Abilities(packet.isInGodMode(), packet.isFlying(), packet.isFlightAllowed(), packet.isInCreativeMode(),
                    packet.getFlySpeed(), packet.getFOVModifier());
        }

        boolean canZoom() {
            return walkSpeed > 0 && Float.isFinite(walkSpeed * WALK_REFERENCE_FACTOR);
        }

        WrapperPlayServerPlayerAbilities packet(boolean aiming) {
            return new WrapperPlayServerPlayerAbilities(invulnerable, flying, mayFly, creative, flySpeed,
                    aiming ? walkSpeed * WALK_REFERENCE_FACTOR : walkSpeed);
        }
    }
}
