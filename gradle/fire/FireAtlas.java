import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Offline, looping fire animation. No texture generation or noise sampling in the game. */
public final class FireAtlas {
    private static final int SIDE = 32, FRAMES = 32;
    private static final double TAU = 2 * Math.PI;
    private static final int[] PALETTE = {
            0x9555210e, 0xcf9c2c0b, 0xf0da400b, 0xfffb7410, 0xffffa51c,
            0xffffcb42, 0xffffe980, 0xfffff5ba, 0xfffffee9
    };

    private static double mix(double a, double b, double t) { return a + (b-a)*t; }
    private static double ease(double a) { return a*a*(3-2*a); }
    private static double sample(int x, int y, int period) {
        int n = x*0x7164e317 ^ Math.floorMod(y,period)*0x9e3779b9;
        n = (n ^ (n >>> 16))*0x7feb352d;
        n = (n ^ (n >>> 15))*0x846ca68b;
        return (n ^ (n >>> 16)) / 2147483648.0;
    }

    // Tile in the direction of convection so the wrap is another normal frame.
    private static double noise(double x, double y, int period) {
        int ix=(int)Math.floor(x), iy=(int)Math.floor(y);
        double fx=ease(x-ix), fy=ease(y-iy);
        return mix(mix(sample(ix,iy,period),sample(ix+1,iy,period),fx),
                mix(sample(ix,iy+1,period),sample(ix+1,iy+1,period),fx),fy);
    }

    private static int pixel(double x, double y, double t, boolean narrow) {
        double phase = narrow ? 3.1 : 0.0;
        double lift = y - t*1.8;
        double billow = noise(x*4+13+phase,lift*5,9);
        double tongue = noise(x*10+45+phase,lift*10,18);
        double grain = noise(x*24+37,lift*20,36);
        double flow = (0.035+0.085*y)*billow + 0.027*tongue + 0.011*grain;
        double fuel = -2;
        int count = narrow ? 3 : 5;
        for (int i=0; i<count; i++) {
            double u = (double)i/(count-1)-0.5;
            double p = phase + i*2.48;
            double h = (0.80 - 0.45*Math.abs(u)) * (1.0 + 0.19*Math.sin(2*TAU*t+p)
                    + 0.10*Math.sin(3*TAU*t+1.2*p));
            double lean = 0.07*Math.sin(p+TAU*t-6*y) + 0.06*Math.sin(p+2*TAU*t-12*y);
            double centre = 0.5 + u*(narrow ? 0.43 : 0.66) + y*lean + flow;
            double v = y/h;
            double width = (narrow ? 0.19 : 0.164)*(1.0-0.58*Math.min(1,v));
            double d = Math.abs(x-centre)/width;
            fuel = Math.max(fuel, 1.11 - v - d*d*0.71);
        }
        // White foot, distinct forks and detached flakes near the tip.
        double bed = 1.08 - y*3.65 - Math.pow((x-0.5)/(narrow ? 0.35 : 0.49),2);
        fuel = Math.max(fuel,bed) + 0.20*billow + 0.21*tongue + 0.18*grain;
        fuel -= 0.22*Math.max(0, (0.075-y)/0.075);
        fuel -= Math.max(0,Math.abs(x-0.5)-0.4)*8 + Math.max(0,y-0.88)*6;
        if (fuel <= 0) return 0;
        return PALETTE[Math.min(PALETTE.length-1,(int)(fuel*9.6))];
    }

    // One coherent 24^3 temperature field. Integrate groups of three voxels
    // along each axis offline, so the GPU samples just eight sections per fire.
    private static final int SIZE=24, LAYERS=8;
    private static double temperature(double x,double y,double z,double t) {
        double a=y-1.8*t;
        double n=noise(x*5+z*2+13,a*5,9);
        double m=noise(z*6-x*2+37,a*5,9);
        double grain=noise(x*19+z*7+89,a*15,27)+noise(z*21-x*5+44,a*10,18);
        x+=(0.04+0.10*y)*n;
        z+=(0.04+0.10*y)*m;
        // A connected bed of hot gas feeds the narrower, flickering tips.
        double radial=x*x+z*z;
        double heat=1.32-2.28*y-4.15*radial;
        for (int j=0;j<8;j++) {
            double angle=j*TAU/7;
            double r=j==7 ? 0 : 0.26+0.04*Math.sin(angle*2);
            double h=(j==7 ? 0.83 : 0.56)+0.14*Math.sin(2*TAU*t+j*2.84)+0.10*Math.sin(3*TAU*t+angle);
            double dx=x-r*Math.cos(angle)-0.08*y*Math.sin(angle+TAU*t-7*y);
            double dz=z-r*Math.sin(angle)-0.08*y*Math.cos(angle+TAU*t-6*y);
            double reach=y/h;
            double width=0.227-0.132*Math.min(1,reach);
            heat=Math.max(heat,1.03-reach-(dx*dx+dz*dz)*0.64/(width*width));
        }
        double turbulence=Math.min(1,.32+1.6*y);
        return heat+turbulence*(0.14*(n+m)+0.14*grain)-Math.max(0,y-0.87)*6
                -Math.max(0,Math.max(Math.abs(x),Math.abs(z))-.43)*6;
    }

    private static void volume(String root) throws Exception {
        var sheet=new BufferedImage(3*LAYERS*SIZE,SIZE*SIZE,BufferedImage.TYPE_INT_ARGB);
        double[] field=new double[SIZE*SIZE*SIZE];
        int[] stride={1,SIZE,SIZE*SIZE};
        for(int frame=0;frame<SIZE;frame++) {
            for(int z=0;z<SIZE;z++) for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++)
                field[x+SIZE*(y+SIZE*z)] = temperature((x+0.5)/SIZE-0.5,(y+0.5)/SIZE,
                        (z+0.5)/SIZE-0.5, (double)frame/SIZE);
            for(int axis=0;axis<3;axis++) for(int slice=0;slice<LAYERS;slice++)
                for(int v=0;v<SIZE;v++) for(int u=0;u<SIZE;u++) {
                    int at=slice*3*stride[axis]+u*stride[(axis+1)%3]+v*stride[(axis+2)%3];
                    double heat=0, sum=0;
                    for(int k=0;k<3;k++) {
                        double f=Math.max(0,field[at+k*stride[axis]]);
                        heat=Math.max(heat,f);
                        sum+=f;
                    }
                    if (heat<0.035) continue;
                    int colour=PALETTE[Math.min(8,(int)(heat*10.7))]&0xffffff;
                    int alpha=(int)Math.min(224,28+sum*156);
                    sheet.setRGB((axis*LAYERS+slice)*SIZE+u,(frame+1)*SIZE-1-v,alpha<<24|colour);
                }
        }
        ImageIO.write(sheet,"png",Path.of(root,"assets/kvn/textures/particle/burn/volume.png").toFile());
    }

    public static void main(String[] args) throws Exception {
        BufferedImage atlas = new BufferedImage(8*SIDE,8*SIDE,BufferedImage.TYPE_INT_ARGB);
        for (int i=0; i<2*FRAMES; i++) {
            double t=(i%FRAMES)/(double)FRAMES;
            for (int y=0;y<SIDE;y++) for(int x=0;x<SIDE;x++) {
                int rgba = pixel((x+0.5)/SIDE,(y+0.5)/SIDE,t,i>=FRAMES);
                atlas.setRGB((i%8)*SIDE+x,(i/8)*SIDE+SIDE-1-y,rgba);
            }
        }
        Path path = Path.of(args[0],"assets/kvn/textures/particle/burn/front.png");
        Files.createDirectories(path.getParent());
        ImageIO.write(atlas,"png",path.toFile());
        volume(args[0]);
    }
}
