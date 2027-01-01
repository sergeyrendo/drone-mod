import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * Build the Geran-2 engine start from the finished flight loops.
 *
 * java scripts/GeranStart.java <sounds/flight directory> [ffmpeg]
 * java scripts/GeranStart.java --trace <file.ogg> [ffmpeg]
 *
 * The former start was a clean tone rising by an octave, like an air-raid
 * siren. A piston engine catches with separate knocks that run together,
 * while its pitch hardly moves. --trace prints the strongest tone over time.
 */
public class GeranStart {
    static final int RATE=48000;
    static final double LENGTH=1.48;

    public static void main(String[] args) throws Exception {
        String ffmpeg=args.length>(args[0].equals("--trace") ? 2 : 1) ? args[args.length-1] : "ffmpeg";
        if (args[0].equals("--trace")) {
            trace(decode(ffmpeg,Path.of(args[1])));
            return;
        }
        var dir=Path.of(args[0]);
        double[] air=decode(ffmpeg,dir.resolve("geran_2_air.ogg"));
        build(ffmpeg,decode(ffmpeg,dir.resolve("geran_2_frame.ogg")),air,5200,dir.resolve("geran_2_start.ogg"));
        build(ffmpeg,decode(ffmpeg,dir.resolve("geran_2_fly_far.ogg")),air,780,dir.resolve("geran_2_start_far.ogg"));
    }

    static void build(String ffmpeg,double[] loop,double[] air,double high,Path target) throws Exception {
        int n=(int)(LENGTH*RATE);
        double[] x=new double[n];
        double at=RATE*.7, firing=0;
        unit(loop);
        unit(air);
        for (int i=0;i<n;i++) {
            double u=(double)i/n, s=u*u*(3-2*u);
            // The engine turns at nearly its idle speed from the first knock.
            at+=.84+.10*s;
            firing+=(8+34*s)/RATE;
            double beat=firing-Math.floor(firing);
            double knock=Math.min(1,beat*14)*Math.exp(-3.2*beat);
            double depth=.95-.80*curve(new double[][]{{0,0},{.25,.1},{.8,1},{1,1}},u);
            double rough=(1-depth)+depth*1.7*knock;
            x[i]=(sample(loop,at)+.30*sample(air,i+9000))*rough;
        }
        filter(x,62,high);
        unit(x);
        double[][] envelope={{0,0},{.03,.45},{.3,.85},{.62,1},{.8,.66},{1,0}};
        for (int i=0;i<n;i++) x[i]*=curve(envelope,(double)i/n);
        unit(x);
        var pcm=ByteBuffer.allocate(4*n).order(ByteOrder.LITTLE_ENDIAN);
        for (double v:x) pcm.putFloat((float)(.86*Math.tanh(v*.072/.86)));
        var process=new ProcessBuilder(ffmpeg,"-y","-v","error","-f","f32le","-ar",""+RATE,"-ac","1","-i","-",
                "-c:a","libvorbis","-q:a","6",target.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var out=process.getOutputStream()) { out.write(pcm.array()); }
        if (process.waitFor()!=0) throw new IllegalStateException("ffmpeg cannot write "+target);
        System.out.println(target.getFileName());
        trace(decode(ffmpeg,target));
    }

    // Strongest tone between 90 and 2500 Hz and how far it stands out of the sound around it.
    static void trace(double[] x) {
        int size=8192;
        for (double t=.1;t*RATE+size<x.length;t+=.15) {
            double[] re=new double[size], im=new double[size];
            for (int i=0;i<size;i++) re[i]=x[(int)(t*RATE)+i]*(.5-.5*Math.cos(2*Math.PI*i/size));
            fft(re,im,false);
            int lo=90*size/RATE, hi=2500*size/RATE, best=lo;
            double[] power=new double[hi-lo];
            for (int k=lo;k<hi;k++) {
                power[k-lo]=re[k]*re[k]+im[k]*im[k];
                if (power[k-lo]>power[best-lo]) best=k;
            }
            double total=Arrays.stream(power).sum(), near=0;
            for (int k=Math.max(lo,best-3);k<Math.min(hi,best+4);k++) near+=power[k-lo];
            System.out.printf(Locale.ROOT,"  %.2f s  %4.0f Hz  %2.0f%% of the energy%n",t,(double)best*RATE/size,100*near/total);
        }
    }

    static double sample(double[] x,double at) {
        int i=(int)at;
        double f=at-i;
        return x[i%x.length]*(1-f)+x[(i+1)%x.length]*f;
    }

    static double curve(double[][] points,double t) {
        for (int i=1;i<points.length;i++) if (t<=points[i][0])
            return points[i-1][1]+(points[i][1]-points[i-1][1])*(t-points[i-1][0])/(points[i][0]-points[i-1][0]);
        return points[points.length-1][1];
    }

    static void unit(double[] x) {
        double sum=0;
        for (double v:x) sum+=v*v;
        double scale=1/Math.sqrt(sum/x.length);
        for (int i=0;i<x.length;i++) x[i]*=scale;
    }

    static void filter(double[] x,double low,double high) {
        int size=Integer.highestOneBit(x.length*2-1);
        if (size<x.length) size<<=1;
        double[] re=Arrays.copyOf(x,size), im=new double[size];
        fft(re,im,false);
        for (int k=0;k<size;k++) {
            double hz=(double)Math.min(k,size-k)*RATE/size;
            double gain=(1-Math.exp(-Math.pow(hz/low,4)))/(1+Math.pow(hz/high,4));
            re[k]*=gain;
            im[k]*=gain;
        }
        fft(re,im,true);
        System.arraycopy(re,0,x,0,x.length);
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
                    double a=re[j]*c-im[j]*s, b=re[j]*s+im[j]*c;
                    re[j]=re[i]-a; im[j]=im[i]-b;
                    re[i]+=a; im[i]+=b;
                }
            }
        }
        if (inverse) for (int i=0;i<n;i++) { re[i]/=n; im[i]/=n; }
    }

    static double[] decode(String ffmpeg,Path path) throws Exception {
        var process=new ProcessBuilder(ffmpeg,"-v","error","-i",path.toString(),"-ac","1","-ar",""+RATE,"-f","f32le","-")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var bytes=new ByteArrayOutputStream();
        process.getInputStream().transferTo(bytes);
        if (process.waitFor()!=0) throw new IllegalStateException("ffmpeg cannot read "+path);
        var floats=ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        double[] result=new double[floats.remaining()];
        for (int i=0;i<result.length;i++) result[i]=floats.get(i);
        return result;
    }
}
