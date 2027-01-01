package dev.kvn.client;

import com.mojang.math.Axis;
import dev.kvn.SkyRadar;
import dev.kvn.SkyRadar.Contact;
import dev.kvn.SkyRanger;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.kvn.client.SkyRangerClient.*;

/** Shared contact numbers tie the plan, elevation plot and sortable list together. */
public final class SkyRadarScreen extends Screen {
    private static final int GREEN=0xff3aff28, TEXT=0xffeef2f5, DIM=0xffb6c1c9, EDGE=0xff39464f;
    private static final int HEADER=18, ROW=17;
    private static final int[] COLUMNS={0,9,20,33,46,59,69,86,100};
    private static final String[] HEAD={"number","bearing","distance","height","speed","priority","type","iff"};
    private static final String[] FILTERS={"all","hostile","friendly"};
    private final SkyRanger sky;
    private final SkyTerrain map=new SkyTerrain();
    private final Map<Integer,Integer> numbers=new HashMap<>();
    private final List<Track> rows=new ArrayList<>();
    private final List<Area> areas=new ArrayList<>();
    private List<Contact> contacts=List.of();
    static int range=SkyRadar.RANGE;
    private int filter, column, scroll, selected, lastClick, firingAt;
    private boolean reverse;
    private long time;
    private float scale;
    private int w,h,cx,cy,r,top,bottom,right,plotWidth,plotTop,mouseX,mouseY;
    boolean power, acquire, reload;
    int request;

    private record Area(int x,int y,int width,int height,Runnable action) {
        boolean inside(double u,double v) {
            return u>=x && u<x+width && v>=y && v<y+height;
        }
    }

    private record Track(Contact echo,int number,Vec3 delta,int az,int distance,int height,double speed,double priority) {
        int id() { return echo.id(); }
    }

    SkyRadarScreen(SkyRanger sky) {
        super(Component.translatable("kvn.sky.panel.plan"));
        this.sky=sky;
        selected=Math.max(0,sky.lockId());
    }

    @Override protected void init() {
        // Keep text pixel-aligned at the default 854x480 window.
        float density=(float)minecraft.getWindow().getGuiScale();
        scale=Math.min(width/846f,height/475f);
        if (scale*density>=1 && scale*density<1.15f) scale=1/density;
        w=Math.round(width/scale);
        h=Math.round(height/scale);
        cx=w/2;
        r=Math.min((int)(w*0.185f),(int)(h*0.33f));
        top=Math.max(8,(h-2*r-HEADER-62)/3);
        cy=top+HEADER+r;
        bottom=cy+r;
        right=cx+r+13;
        plotWidth=Math.min(w/4,cx-r-16);
        plotTop=bottom-2*plotWidth/3;
    }

    void update(List<Contact> data) {
        contacts=data;
        numbers.keySet().removeIf(id -> data.stream().noneMatch(c -> c.id()==id));
        for (Contact c:data) {
            if (numbers.containsKey(c.id())) continue;
            int n=0;
            while (numbers.containsValue(n)) n++;
            numbers.put(c.id(),n);
        }
        if (!numbers.containsKey(selected)) selected=0;
        if (firingAt!=sky.lockId() || !minecraft.isWindowActive()) firingAt=0;
    }

    boolean missile;
    void consume() { power=acquire=reload=missile=false; request=0; }
    boolean firing() { return firingAt>0 && sky.lockId()==firingAt && sky.sightState()==SkyRanger.READY && sky.canFire(); }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() {
        map.close();
        firingAt=0;
    }

    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.getVehicle()!=sky || !sky.isAlive()
                || sky.seat(minecraft.player)<SkyRanger.GUNNER) onClose();
        else if (!minecraft.isWindowActive()) firingAt=0;
    }

    private void lock(int id) {
        if (!sky.radarOn() || id<=0 && sky.lockId()<=0) return;
        firingAt=0;
        request=id;
        acquire=true;
    }

    private void select(int id) {
        long now=Util.getMillis();
        selected=id;
        if (lastClick==id && now-time<350) {
            if (id!=sky.lockId()) lock(id);
            lastClick=0;
        } else {
            lastClick=id;
            time=now;
        }
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if (CONSOLE.matches(key,scan)) onClose();
        else if (RADAR.matches(key,scan)) power=true;
        else if (LOCK.matches(key,scan)) lock(selected);
        else if (RELOAD.matches(key,scan)) reload=true;
        else if (MISSILE.matches(key,scan) && sky instanceof dev.kvn.Pantsir) missile=true;
        else return super.keyPressed(key,scan,modifiers);
        return true;
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button!=0) return false;
        for (int i=areas.size()-1;i>=0;i--) {
            Area area=areas.get(i);
            if (area.inside(x/scale,y/scale)) {
                area.action.run();
                return true;
            }
        }
        return false;
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        if (button==0) firingAt=0;
        return super.mouseReleased(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double delta) {
        if (x/scale>=right) scroll=Mth.clamp(scroll-(int)Math.signum(delta),0,Math.max(0,rows.size()-capacity()));
        else if (Math.hypot(x/scale-cx,y/scale-cy)<r) {
            var scales=SkyRadar.scales(sky);
            int index=scales.indexOf(range)+(delta>0 ? -1 : 1);
            range=scales.get(Mth.clamp(index,0,scales.size()-1));
        }
        else return false;
        return true;
    }

    private String tr(String key) { return Component.translatable("kvn.sky.panel."+key).getString(); }
    private String key(KeyMapping key) {
        String name=key.saveString();
        if (name.startsWith("key.keyboard.") && name.length()==14) return name.substring(13).toUpperCase(Locale.ROOT);
        return key.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
    }
    private void text(GuiGraphics g,String s,int x,int y,int color) {
        g.drawString(font,s,x,y,color,false);
    }
    private void center(GuiGraphics g,String s,int x,int y,int color) {
        text(g,s,x-font.width(s)/2,y,color);
    }
    private void panel(GuiGraphics g,String label,int x,int y,int width,int height) {
        g.fill(x,y,x+width,y+height,0xf5182029);
        g.fill(x,y,x+width,y+HEADER,0xff2a323b);
        g.renderOutline(x,y,width,height,EDGE);
        text(g,label,x+5,y+5,TEXT);
    }
    private boolean over(int x,int y,int width,int height) {
        return mouseX>=x && mouseX<x+width && mouseY>=y && mouseY<y+height;
    }
    private void button(GuiGraphics g,String s,int x,int y,int width,boolean enabled,boolean lit,Runnable action) {
        boolean hover=enabled && over(x,y,width,20);
        if (enabled) areas.add(new Area(x,y,width,20,action));
        g.fill(x,y,x+width,y+20,hover?0xff36434e:lit?0xff183829:0xff161e25);
        g.renderOutline(x,y,width,20,hover?DIM:lit?0xff40914c:EDGE);
        center(g,s,x+width/2,y+6,!enabled?0xff82909b:lit?GREEN:TEXT);
    }

    private void collect(float partial) {
        rows.clear();
        if (!sky.radarOn() || contacts.isEmpty()) {
            scroll = 0;
            return;
        }
        // Resolve interpolated world positions once. Rust filters and sorts the
        // frame in one call, returning the source index in the last column.
        var origin = sky.radarOrigin(partial);
        var velocity = sky.getDeltaMovement();
        var offsets = new Vec3[contacts.size()];
        var frame = new double[NativeClient.RADAR_COLUMNS * contacts.size()];
        for (int i = 0, j = 0; i < contacts.size(); i++) {
            var c = contacts.get(i);
            Vec3 d = offsets[i] = c.position(sky.level(), partial).subtract(origin);
            frame[j++] = d.x;
            frame[j++] = d.y;
            frame[j++] = d.z;
            frame[j++] = c.motion().x;
            frame[j++] = c.motion().y;
            frame[j++] = c.motion().z;
            frame[j++] = numbers.get(c.id());
            frame[j++] = c.type().ordinal();
            frame[j++] = c.friendly() ? 1 : 0;
        }
        int count = NativeClient.radar(frame, velocity.x, velocity.y, velocity.z, filter, column, reverse);
        for (int i = 0; i < count; i++) {
            int j = i * NativeClient.RADAR_COLUMNS;
            int index = (int) frame[j + 8];
            rows.add(new Track(contacts.get(index), (int) frame[j], offsets[index],
                    (int) frame[j+1], (int) frame[j+2], (int) frame[j+3], frame[j+4], frame[j+5]));
        }
        scroll=Mth.clamp(scroll,0,Math.max(0,rows.size()-capacity()));
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        mouseX=(int)(mx/scale);
        mouseY=(int)(my/scale);
        areas.clear();
        collect(partial);
        g.fill(0,0,width,height,0xb70c1014);
        g.pose().pushPose();
        g.pose().scale(scale,scale,1);
        plan(g,partial);
        plot(g);
        list(g);
        controls(g);
        g.pose().popPose();
    }

    private void symbol(GuiGraphics g,Track t,int x,int y) {
        boolean locked=sky.lockId()==t.id(), focus=selected==t.id();
        int color=locked?0xffffda67:focus?0xffe1ffcb:GREEN;
        Vec3 velocity=t.echo.motion();
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().mulPose(Axis.ZP.rotation((float)Math.atan2(velocity.x,-velocity.z)));
        if (t.speed>1) g.fill(0,5,1,5+Math.min(12,(int)(t.speed/2)),0xaa39da30);
        g.fill(-1,-4,1,4,color);
        g.fill(-4,0,4,1,color);
        if (t.echo.type()==SkyRadar.Type.MAVIC || t.echo.type()==SkyRadar.Type.FPV) {
            g.fill(-4,-2,-3,3,color);
            g.fill(3,-2,4,3,color);
        } else {
            g.fill(-2,-1,2,0,color);
            g.fill(-2,3,2,4,color);
        }
        g.pose().popPose();
        if (locked || focus || over(x-5,y-5,11,11)) g.renderOutline(x-6,y-6,12,12,color);
        else if (t.echo.friendly()) g.fill(x-3,y-6,x+4,y-5,color);
        g.drawString(font,""+t.number,x+7,y-6,color);
        areas.add(new Area(x-6,y-7,19,14,()->select(t.id())));
    }

    private void plan(GuiGraphics g,float partial) {
        panel(g,tr("plan"),cx-r-1,top,2*r+2,bottom-top+1);
        map.draw(g,cx-r,cy-r,2*r,sky.radarOrigin(partial),range);
        SkyScope.plan(g,cx,cy,r,sky,partial);
        center(g,"0°",cx,cy-r+4,GREEN);
        center(g,"180°",cx,cy+r-11,GREEN);
        text(g,"270°",cx-r+4,cy-4,GREEN);
        text(g,"90°",cx+r-21,cy-4,GREEN);
        text(g,sky.radarOn()?tr("radar"):tr("off"),cx-r+6,bottom-13,GREEN);
        text(g,Component.translatable("kvn.sky.range",range).getString()+"   360°",cx+r-75,bottom-13,GREEN);
        g.fill(cx-2,cy-2,cx+2,cy+2,GREEN);
        for (var t:rows) {
            if (t.delta.horizontalDistance()>range) continue;
            int x=cx+(int)Math.round(t.delta.x*r/range),y=cy+(int)Math.round(t.delta.z*r/range);
            symbol(g,t,x,y);
        }
    }

    private void plot(GuiGraphics g) {
        int x0=30, y0=bottom-14, dx=plotWidth-31, dy=y0-plotTop-HEADER-5;
        panel(g,tr("plot"),7,plotTop,plotWidth,bottom-plotTop+1);
        int low=rows.stream().mapToInt(Track::height).min().orElse(0);
        int high=rows.stream().mapToInt(Track::height).max().orElse(0);
        int step=16;
        while (step*4<high || step*2 < -low) step*=2;
        int min=low<0?-step*2:0;
        int max=Math.max(4*step,min+step*5);
        for (int i=min;i<=max;i+=step) {
            int y=y0-(i-min)*dy/(max-min);
            g.fill(x0,y,x0+dx,y+1,EDGE);
            text(g,""+i,x0-3-font.width(""+i),y-3,DIM);
        }
        for (int i=0;i<6;i++) {
            int x=x0+i*dx/6;
            g.fill(x,y0-dy,x+1,y0+1,EDGE);
            center(g,i*60+"°",x,y0+4,DIM);
        }
        for (var t:rows) {
            int x=x0+t.az*(dx-12)/360, y=y0-(t.height-min)*dy/(max-min);
            g.fill(x,y,x+1,y0+1,0x7037df27);
            symbol(g,t,x,y);
        }
    }

    private int capacity() { return (bottom-top-HEADER-ROW-3)/ROW; }

    private void list(GuiGraphics g) {
        int width=w-right-7, full=width-6;
        panel(g,tr("list"),right,top,width,bottom-top+1);
        String label=tr("filter")+"  "+tr(FILTERS[filter]);
        int fx=w-25-font.width(label);
        text(g,label,fx,top+5,over(fx,top,w-fx,HEADER)?GREEN:DIM);
        for (int i=0;i<3;i++) {
            int y=top+5+i*4, x=w-21+(i==1?5:1);
            g.fill(w-21,y,w-11,y+1,DIM);
            g.fill(x,y-1,x+3,y+2,TEXT);
        }
        areas.add(new Area(fx-3,top,w-fx,HEADER,()->{
            filter=(filter+1)%FILTERS.length;
            scroll=selected=lastClick=0;
        }));
        int y=top+HEADER;
        for (int i=0;i<HEAD.length;i++) {
            int x=right+3+full*COLUMNS[i]/100, end=right+3+full*COLUMNS[i+1]/100;
            String s=tr(HEAD[i])+(i==column?(reverse?"-":"+"):"");
            center(g,s,(x+end)/2,y+5,over(x,y,end-x,ROW)?GREEN:DIM);
            int index=i;
            areas.add(new Area(x,y,end-x,ROW,()->{
                reverse=column==index?!reverse:index==5;
                column=index;
                scroll=0;
            }));
        }
        y+=ROW;
        if (rows.isEmpty()) center(g,tr(sky.radarOn()?"empty":"off"),right+width/2,y+12,DIM);
        for (int i=scroll;i<Math.min(scroll+capacity(),rows.size());i++,y+=ROW) {
            Track t=rows.get(i);
            boolean lock=t.id()==sky.lockId(), focus=t.id()==selected;
            if (focus || lock || over(right,y,width,ROW)) {
                g.fill(right+2,y,right+width-2,y+ROW,focus?0xff383f47:0xff29323b);
                g.renderOutline(right+2,y,full*9/100,ROW,lock?0xffffda67:DIM);
            }
            String[] cells={""+t.number,""+t.az,""+t.distance,""+t.height,decimal(t.speed),decimal(t.priority),
                    tr(t.echo.type().name().toLowerCase(Locale.ROOT)),tr(t.echo.friendly()?"ally":"other")};
            for (int c=0;c<cells.length;c++) {
                int mid=right+3+full*(COLUMNS[c]+COLUMNS[c+1])/200;
                center(g,cells[c],mid,y+5,lock?0xffffda67:focus?TEXT:DIM);
            }
            areas.add(new Area(right,y,width,ROW,()->select(t.id())));
        }
        if (rows.size()>capacity()) {
            int track=capacity()*ROW, start=top+HEADER+ROW;
            g.fill(w-10,start+track*scroll/rows.size(),w-8,start+track*(scroll+capacity())/rows.size(),DIM);
        }
    }

    private static String decimal(double d) { return String.format(Locale.ROOT,"%.1f",d); }

    private void controls(GuiGraphics g) {
        int x=cx-r+5,y=bottom+6,wide=2*r-10;
        int split=wide*58/100;
        panel(g,tr("control"),x,y,split-3,43);
        panel(g,tr("gun"),x+split,y,wide-split,43);
        int size=(split-13)/2;
        button(g,key(RADAR)+"  "+tr("search"),x+3,y+20,size,true,sky.radarOn(),()->power=true);
        button(g,tr("scale")+" "+range,x+size+6,y+20,size,true,false,()->{
            var scales=SkyRadar.scales(sky);
            int index=scales.indexOf(range);
            range=index==0 ? scales.getLast() : scales.get(index-1);
        });
        boolean locked=sky.lockId()>0;
        boolean release=locked && (selected==0 || selected==sky.lockId());
        button(g,key(LOCK)+" "+tr(release?"release":"lock"),x+split+3,y+20,65,
                sky.radarOn() && (locked || selected>0),locked,()->lock(selected));
        boolean gunner=sky.seat(minecraft.player)==SkyRanger.GUNNER;
        boolean ready=locked && sky.sightState()==SkyRanger.READY && sky.canFire();
        String ammo=sky.reload()>0?decimal(sky.reload()/20d):""+sky.ammo();
        if (gunner) {
            text(g,key(RELOAD)+"  "+ammo,x+wide-40,y+5,DIM);
            areas.add(new Area(x+wide-45,y,45,HEADER,()->reload=true));
        }
        String fire=tr(gunner?"fire":"observer");
        if (gunner && sky instanceof dev.kvn.Pantsir truck && truck.overheated())
            fire=net.minecraft.network.chat.Component.translatable("kvn.sky.optic.overheat").getString();
        button(g,fire,x+split+71,y+20,wide-split-74,gunner && ready,firing(),()->firingAt=sky.lockId());
        button(g,key(CONSOLE)+"  "+tr("close"),w-92,bottom+6,85,true,false,this::onClose);
        if (gunner && sky instanceof dev.kvn.Pantsir truck)
            button(g,key(MISSILE)+"  "+truck.missiles()+"/12",w-92,bottom+28,85,
                    truck.launchReady(),false,()->missile=true);
    }
}
