// java -cp <gson.jar> blockbench/PantsirRocket.java path/to/Ammo/57E6.bbmodel
import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import javax.imageio.ImageIO;

class PantsirRocket {
    public static void main(String[] args) throws IOException {
        Path rocket=Path.of(args[0]);
        export(rocket,false);
        export(rocket.resolveSibling("Round-30mm.bbmodel"),true);
    }

    private static void export(Path source,boolean casing) throws IOException {
        String name=casing ? "case" : "57e6";
        var model=JsonParser.parseString(Files.readString(source)).getAsJsonObject();
        Path assets=Path.of("src/main/resources/assets/kvn");
        var atlas=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        int i=0;
        for (var entry:model.getAsJsonArray("textures")) {
            String data=entry.getAsJsonObject().get("source").getAsString();
            var png=ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(data.substring(data.indexOf(',')+1))));
            if (i>=16 || png.getWidth()!=16 || png.getHeight()!=16) throw new IOException("Unexpected atlas in "+source);
            atlas.setRGB(16*(i%4),16*(i/4),16,16,png.getRGB(0,0,16,16,null,0,16),0,16);
            i++;
        }
        var vertices=new ByteArrayOutputStream();
        var floats=new DataOutputStream(vertices);
        int count=0;
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        for (var entry:model.getAsJsonArray("elements")) {
            var mesh=entry.getAsJsonObject();
            if (mesh.get("name").getAsString().equals("Металлическая опора")) continue;
            var pivot=mesh.getAsJsonArray("origin");
            var points=mesh.getAsJsonObject("vertices");
            for (var face:mesh.getAsJsonObject("faces").asMap().values()) {
                var f=face.getAsJsonObject();
                int tile=f.get("texture").getAsInt();
                var ids=f.getAsJsonArray("vertices");
                if (casing) {
                    // Strip the projectile and leave the brass neck open.
                    double low=Double.POSITIVE_INFINITY, high=Double.NEGATIVE_INFINITY;
                    for (var id:ids) {
                        double y=points.getAsJsonArray(id.getAsString()).get(1).getAsDouble()+pivot.get(1).getAsDouble();
                        low=Math.min(low,y);
                        high=Math.max(high,y);
                    }
                    if (high>9.731 || low>0.02 && high-low<0.0001) continue;
                }
                if (ids.size()<3 || ids.size()>4 || tile<0 || tile>=i) throw new IOException("Invalid face");
                for (int j=0;j<4;j++) {
                    String key=ids.get(Math.min(j,ids.size()-1)).getAsString();
                    var point=points.getAsJsonArray(key);
                    var uv=f.getAsJsonObject("uv").getAsJsonArray(key);
                    double height=point.get(1).getAsDouble()+pivot.get(1).getAsDouble();
                    min=Math.min(min,height);
                    max=Math.max(max,height);
                    // The mesh stands on +Y. In flight its tip is the origin and +Z points aft.
                    floats.writeFloat(point.get(0).getAsFloat()+pivot.get(0).getAsFloat());
                    float z=point.get(2).getAsFloat()+pivot.get(2).getAsFloat();
                    floats.writeFloat(casing ? (float)(height-4.82) : z);
                    floats.writeFloat(casing ? z : (float)(55.51-height));
                    floats.writeFloat((16*(tile%4)+uv.get(0).getAsFloat())/64);
                    floats.writeFloat((16*(tile/4)+uv.get(1).getAsFloat())/64);
                }
                count++;
            }
        }
        if (Math.abs(max-(casing?9.73:55.51))>0.001 || Math.abs(min-(casing?-0.09:1.97))>0.001)
            throw new IOException("Unexpected dimensions "+source+" "+min+".."+max);
        try (var out=new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(assets.resolve("models/pantsir_"+name+".mesh.gz"))))) {
            out.writeInt(1);
            out.writeInt(name.length());
            out.writeBytes(name);
            for (int j=0;j<3;j++) out.writeFloat(0);
            out.writeInt(count);
            vertices.writeTo(out);
        }
        ImageIO.write(atlas,"png",assets.resolve("textures/entity/pantsir_"+name+".png").toFile());
        System.out.println(name+": "+count+" faces, "+i+" tiles");
    }
}
