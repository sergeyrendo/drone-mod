import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Cut the Geran-4 pass whistle out of the supplied flyover, see SOUND_CREDITS.md.
 *
 * java scripts/GeranWhistle.java <7705851188989660448@uasaverbot.mp4> <output.ogg> [ffmpeg]
 *
 * The falling note is the recording's own. It is followed through the spectrum
 * and lifted out of the motor roar, which the game already plays separately.
 * The original 4.8 to 2.9 kHz is painful on headphones, so the note is moved
 * down an octave. Its fall, timing and flutter stay as recorded. No air noise
 * is mixed in: with it the pass sounded like a car going by.
 */
public class GeranWhistle {
    static final int RATE=48000, SIZE=4096, HOP=512;
    // The nearest point is CLOSEST seconds into the file. DroneAudio starts it that much early.
    static final double START=3.35, CLOSEST=3, LENGTH=6.4;
    static final double TRANSPOSE=.5, LEVEL=.4;

    public static void main(String[] args) throws Exception {
        String ffmpeg=args.length>2 ? args[2] : "ffmpeg";
        double lead=.2;
        float[] source=decode(ffmpeg,args[0],START-lead,LENGTH+2*lead);
        int frames=(source.length-SIZE)/HOP;
        double[][] re=new double[frames][], im=new double[frames][];
        double[] window=new double[SIZE];
        for (int i=0;i<SIZE;i++) window[i]=Math.sqrt(.5-.5*Math.cos(2*Math.PI*i/SIZE));
        for (int f=0;f<frames;f++) {
            re[f]=new double[SIZE];
            im[f]=new double[SIZE];
            for (int i=0;i<SIZE;i++) re[f][i]=source[f*HOP+i]*window[i];
            fft(re[f],im[f],false);
        }
        double[] ridge=follow(re,im,frames,lead);

        double[] tone=new double[source.length], quadrature=new double[source.length];
        for (int f=0;f<frames;f++) {
            double[] tr=new double[SIZE], ti=new double[SIZE];
            for (int k=1;k<SIZE/2;k++) {
                double hz=(double)k*RATE/SIZE;
                double note=Math.exp(-Math.pow((hz-ridge[f])/75,4));
                // One-sided spectrum: the note comes back as a rotating phasor.
                tr[k]=2*re[f][k]*note; ti[k]=2*im[f][k]*note;
            }
            fft(tr,ti,true);
            for (int i=0;i<SIZE;i++) {
                tone[f*HOP+i]+=tr[i]*window[i];
                quadrature[f*HOP+i]+=ti[i]*window[i];
            }
        }
        // Turn the phasor back by part of its own frequency. Resampling would stretch the pass.
        double phase=0;
        for (int i=0;i<tone.length;i++) {
            double p=Math.clamp((i-SIZE/2.)/HOP,0,frames-1.001);
            int f=(int)p;
            phase+=2*Math.PI*(1-TRANSPOSE)*(ridge[f]+(ridge[f+1]-ridge[f])*(p-f))/RATE;
            tone[i]=tone[i]*Math.cos(phase)+quadrature[i]*Math.sin(phase);
        }
        // Even out the phone's automatic gain on the note, then draw one pass
        // that swells over three seconds instead of cutting in.
        level(tone,.72);
        normalise(tone);
        int offset=(int)(lead*RATE), n=(int)(LENGTH*RATE);
        double[][] note={{0,0},{.9,.09},{1.7,.30},{2.4,.68},{2.95,1},{3.4,.93},{4.2,.60},{5.2,.27},{LENGTH,0}};
        double[] mix=new double[n];
        double peak=0;
        for (int i=0;i<n;i++) {
            double t=(double)i/RATE;
            mix[i]=Math.tanh(.3*tone[offset+i]*curve(note,t));
            peak=Math.max(peak,Math.abs(mix[i]));
        }
        var pcm=ByteBuffer.allocate(4*n).order(ByteOrder.LITTLE_ENDIAN);
        for (double v:mix) pcm.putFloat((float)(v*LEVEL/peak));
        encode(ffmpeg,pcm.array(),args[1]);
        for (double t=0;t<LENGTH;t+=.25) {
            int f=Math.min(frames-1,(int)(((t+lead)*RATE-SIZE/2.)/HOP));
            double sum=0;
            for (int i=(int)(t*RATE);i<Math.min(n,(int)((t+.25)*RATE));i++) sum+=mix[i]*mix[i]*LEVEL*LEVEL/peak/peak;
            System.out.printf(Locale.ROOT,"%.2f s  note %.0f Hz  %.1f dB%n",t,ridge[Math.max(0,f)]*TRANSPOSE,
                    10*Math.log10(sum/(RATE*.25)+1e-12));
        }
    }

    // Best continuous path through the spectrum. The note only ever falls during
    // the pass, from about 5 kHz to 2.9 kHz. Broadband knocks cannot capture it.
    static double[] follow(double[][] re,double[][] im,int frames,double lead) {
        int lo=2700*SIZE/RATE, hi=5250*SIZE/RATE, width=hi-lo;
        double[][] score=new double[frames][width];
        int[][] from=new int[frames][width];
        for (int f=0;f<frames;f++) {
            double[] power=new double[width+40];
            for (int k=0;k<power.length;k++) power[k]=Math.pow(re[f][lo-20+k],2)+Math.pow(im[f][lo-20+k],2);
            for (int k=0;k<width;k++) {
                double around=0;
                for (int j=4;j<=20;j++) around+=power[k+20-j]+(k+20+j<power.length ? power[k+20+j] : power[k+20-j]);
                // Mean power, not mean level: gaps left by the codec must not look like peaks.
                double contrast=Math.clamp(Math.log((power[k+20]+1e-12)/(around/34+1e-12)),0,4);
                double best=Double.NEGATIVE_INFINITY;
                if (f==0) best=0;
                else for (int step=-1;step<=4;step++) {
                    int p=k+step;
                    if (p<0 || p>=width) continue;
                    double value=score[f-1][p]-.05*Math.abs(step);
                    if (value>best) { best=value; from[f][k]=p; }
                }
                score[f][k]=best+contrast;
            }
        }
        int at=0;
        for (int k=1;k<width;k++) if (score[frames-1][k]>score[frames-1][at]) at=k;
        double[] path=new double[frames], smooth=new double[frames];
        for (int f=frames-1;f>=0;f--) {
            path[f]=(double)(at+lo)*RATE/SIZE;
            at=from[f][at];
        }
        for (int f=0;f<frames;f++) {
            double sum=0, weight=0;
            for (int j=-5;j<=5;j++) if (f+j>=0 && f+j<frames) {
                sum+=path[f+j]*(6-Math.abs(j));
                weight+=6-Math.abs(j);
            }
            smooth[f]=sum/weight;
        }
        return smooth;
    }

    static void level(double[] x,double amount) {
        int block=RATE/20;
        double[] rms=new double[x.length/block+1];
        double max=0;
        for (int b=0;b<rms.length;b++) {
            double sum=0;
            int n=0;
            for (int i=Math.max(0,(b-1)*block);i<Math.min(x.length,(b+2)*block);i++,n++) sum+=x[i]*x[i];
            rms[b]=Math.sqrt(sum/Math.max(1,n));
            max=Math.max(max,rms[b]);
        }
        for (int i=0;i<x.length;i++) {
            double p=Math.clamp((double)i/block-.5,0,rms.length-1.001);
            int b=(int)p;
            double local=rms[b]+(rms[b+1]-rms[b])*(p-b);
            x[i]/=Math.pow(Math.max(local,max*.03),amount);
        }
    }

    static void normalise(double[] x) {
        double sum=0;
        for (double v:x) sum+=v*v;
        double scale=1/Math.sqrt(sum/x.length);
        for (int i=0;i<x.length;i++) x[i]*=scale;
    }

    static double curve(double[][] points,double t) {
        for (int i=1;i<points.length;i++) if (t<=points[i][0]) {
            double u=(t-points[i-1][0])/(points[i][0]-points[i-1][0]);
            return points[i-1][1]+(points[i][1]-points[i-1][1])*u*u*(3-2*u);
        }
        return 0;
    }

    static void fft(double[] re,double[] im,boolean inverse) {
        int n=re.length;
        for (int i=1,j=0;i<n;i++) {
            int bit=n>>1;
            for (;(j&bit)!=0;bit>>=1) j^=bit;
            j^=bit;
            if (i<j) {
                double t=re[i]; re[i]=re[j]; re[j]=t;
                t=im[i]; im[i]=im[j]; im[j]=t;
            }
        }
        for (int size=2;size<=n;size<<=1) {
            double angle=(inverse ? 2 : -2)*Math.PI/size;
            for (int k=0;k<size/2;k++) {
                double c=Math.cos(angle*k), s=Math.sin(angle*k);
                for (int i=k;i<n;i+=size) {
                    int j=i+size/2;
                    double x=re[j]*c-im[j]*s, y=re[j]*s+im[j]*c;
                    re[j]=re[i]-x; im[j]=im[i]-y;
                    re[i]+=x; im[i]+=y;
                }
            }
        }
        if (inverse) for (int i=0;i<n;i++) { re[i]/=n; im[i]/=n; }
    }

    static float[] decode(String ffmpeg,String path,double start,double seconds) throws Exception {
        var process=new ProcessBuilder(ffmpeg,"-v","error","-ss",""+start,"-i",path,"-t",""+seconds,
                "-ac","1","-ar",""+RATE,"-f","f32le","-").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var bytes=new ByteArrayOutputStream();
        process.getInputStream().transferTo(bytes);
        if (process.waitFor()!=0) throw new IllegalStateException("ffmpeg cannot read "+path);
        var floats=ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        float[] result=new float[floats.remaining()];
        floats.get(result);
        return result;
    }

    static void encode(String ffmpeg,byte[] pcm,String path) throws Exception {
        Files.createDirectories(Path.of(path).toAbsolutePath().getParent());
        var process=new ProcessBuilder(ffmpeg,"-y","-v","error","-f","f32le","-ar",""+RATE,"-ac","1","-i","-",
                "-c:a","libvorbis","-q:a","6",path).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var out=process.getOutputStream()) { out.write(pcm); }
        if (process.waitFor()!=0) throw new IllegalStateException("ffmpeg cannot write "+path);
    }
}
