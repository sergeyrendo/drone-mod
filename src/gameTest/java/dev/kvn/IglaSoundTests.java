package dev.kvn;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder("kvn")
@PrefixGameTestTemplate(false)
public final class IglaSoundTests {
    private static ServerPlayer listener(GameTestHelper test,String name,List<SoundEvent> received) {
        var world=test.getLevel();
        var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),name),false);
        var player=new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
            @Override public int getTicksUsingItem() {return Igla.LOCK_TICKS+1;}
        };
        player.getAbilities().instabuild=true;
        player.connection=new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),
                player,cookie) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) received.add(sound.getSound().value());
            }
            @Override public void send(Packet<?> packet,PacketSendListener listener) {send(packet);}
        };
        return player;
    }

    @GameTest(template="flight")
    @SuppressWarnings("unchecked")
    public static void twoListeners(GameTestHelper test) throws ReflectiveOperationException {
        var world=test.getLevel();
        var shooterSounds=new ArrayList<SoundEvent>();
        var observerSounds=new ArrayList<SoundEvent>();
        var shooter=listener(test,"sound-operator",shooterSounds);
        var observer=listener(test,"sound-observer",observerSounds);
        var drone=test.spawn(KvnMod.FLYING_DRONE.get(),6,4,9);
        var center=Igla.center(drone,1);
        shooter.setPos(center.add(0,-shooter.getEyeHeight(),-6));
        shooter.setYRot(0);
        shooter.setXRot(0);
        observer.setPos(shooter.position().add(3,0,0));
        var stack=new ItemStack(KvnMod.IGLA.get());
        shooter.setItemInHand(InteractionHand.MAIN_HAND,stack);
        shooter.startUsingItem(InteractionHand.MAIN_HAND);
        // NeoForge exposes an unmodifiable view. Install two local packet sinks
        // only for this synchronous broadcast, without joining a network server.
        var field=PlayerList.class.getDeclaredField("players");
        field.setAccessible(true);
        var listeners=(List<ServerPlayer>)field.get(world.getServer().getPlayerList());
        listeners.add(shooter);
        listeners.add(observer);
        try {
            var igla=(Igla)stack.getItem();
            igla.onUseTick(world,shooter,stack,71000);
            test.assertTrue(Igla.targetId(stack)==drone.getId(),"No search target");
            StackData.update(stack,tag->tag.putLong("IglaSince",world.getGameTime()-Igla.LOCK_TICKS));
            igla.onUseTick(world,shooter,stack,70970);
            test.assertTrue(Igla.locked(stack),"No operator lock");
            test.assertTrue(shooterSounds.isEmpty() && observerSounds.isEmpty(),"Interface sounds sent by server");
            new Igla.Fire(drone.getId()).handle(shooter);
            var expected=List.of(KvnMod.IGLA_FIRE.get());
            test.assertTrue(shooterSounds.equals(expected),"Expected one launch at operator, got "+shooterSounds);
            test.assertTrue(observerSounds.equals(expected),"Expected one launch at observer, got "+observerSounds);
            test.assertTrue(!Igla.locked(stack),"Lock still active after launch");
        } finally {
            listeners.remove(observer);
            listeners.remove(shooter);
            world.getEntitiesOfClass(IglaMissile.class,shooter.getBoundingBox().inflate(2),
                    m->m.getOwner()==shooter).forEach(IglaMissile::discard);
            drone.discard();
        }
        test.succeed();
    }
}
