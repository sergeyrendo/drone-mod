package dev.kvn.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A tumbling lump of the struck block. It stays where it lands and then crumbles. */
final class Clod extends TextureSheetParticle {
    private static final int CRUMBLE=18;
    private static final float[] SHADE={.5f,1,.8f,.8f,.62f,.62f};
    private final float u0,u1,v0,v1,half,speed;
    private final Vector3f axis;
    private final Vector3f corner=new Vector3f();
    private final Quaternionf rotation=new Quaternionf();
    private float angle,lastAngle;

    Clod(ClientLevel level,Vec3 at,Vec3 velocity,BlockState state,float size) {
        super(level,at.x,at.y,at.z);
        setSprite(Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(state));
        half=size*.5f;
        setSize(size*.8f,size*.8f);
        setPos(at.x,at.y,at.z);
        setParticleSpeed(velocity.x,velocity.y,velocity.z);
        gravity=1.25f;
        friction=.982f;
        lifetime=70+random.nextInt(70);
        // A few texels of the block, as in the vanilla breaking particles.
        float span=Mth.clamp(size*1.4f,.19f,.5f), u=random.nextFloat()*(1-span), v=random.nextFloat()*(1-span);
        u0=sprite.getU(u); u1=sprite.getU(u+span);
        v0=sprite.getV(v); v1=sprite.getV(v+span);
        axis=new Vector3f(random.nextFloat()-.5f,random.nextFloat()-.5f,random.nextFloat()+.01f).normalize();
        angle=lastAngle=random.nextFloat()*Mth.TWO_PI;
        speed=(.22f+.4f*random.nextFloat())*(random.nextBoolean() ? 1 : -1);
        float tone=.68f+.3f*random.nextFloat();
        setColor(tone,tone,tone);
    }

    @Override public void tick() {
        lastAngle=angle;
        super.tick();
        if (!onGround) angle+=speed;
    }

    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.TERRAIN_SHEET; }

    @Override public void render(VertexConsumer out,Camera camera,float partial) {
        var eye=camera.getPosition();
        float x=(float)(Mth.lerp(partial,xo,this.x)-eye.x), y=(float)(Mth.lerp(partial,yo,this.y)-eye.y)+half*.8f;
        float z=(float)(Mth.lerp(partial,zo,this.z)-eye.z);
        float h=half*Math.min(1,(lifetime-age-partial)/CRUMBLE);
        if (h<=0) return;
        int light=getLightColor(partial);
        rotation.rotationAxis(Mth.lerp(partial,lastAngle,angle),axis);
        for (int face=0;face<6;face++) {
            float shade=SHADE[face];
            for (int j=0;j<4;j++) {
                float a=j==1 || j==2 ? 1 : -1, b=j>1 ? 1 : -1, c=(face&1)==0 ? -1 : 1;
                // Wind every face outwards.
                if (c<0) a=-a;
                switch (face>>1) {
                    case 0 -> corner.set(b,c,a);
                    case 1 -> corner.set(a,b,c);
                    default -> corner.set(c,a,b);
                }
                corner.mul(h).rotate(rotation);
                out.addVertex(x+corner.x,y+corner.y,z+corner.z).setUv(a>0 ? u1 : u0,b>0 ? v0 : v1)
                        .setColor(rCol*shade,gCol*shade,bCol*shade,1).setLight(light);
            }
        }
    }
}
