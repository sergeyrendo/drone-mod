#version 150
uniform sampler2D Sampler0;
uniform vec3 Link; // reception loss, seconds, aspect
in vec2 uv;
out vec4 fragColor;

float noise(vec2 p) {
    vec3 q=fract(p.xyx*vec3(.1031,.1030,.0973));
    q+=dot(q,q.yzx+33.33);
    return fract((q.x+q.y)*q.z);
}

void main() {
    float loss=Link.x, time=Link.y, frame=floor(time*30.0);
    vec2 raster=vec2(420.0*Link.z,420.0);
    vec2 cell=floor(uv*raster);
    float line=noise(vec2(cell.y,frame));
    // Slow fading, a wandering band of poor reception and occasional torn lines.
    float flutter=.5+.3*sin(time*5.27)+.2*sin(time*14.6);
    float band=abs(fract(uv.y*.82+time*.47+.053*sin(time*4.3))-.5);
    float drop=1.0-smoothstep(.01,.15,band);
    float bad=clamp(loss*(.74+.26*flutter+.42*drop),0.0,1.0);
    float weak=smoothstep(.33,.94,loss);
    float tear=smoothstep(.985-.055*weak,1.0,line)*bad*bad;
    float sync=weak*drop*(.4+.6*flutter);
    vec2 p=uv;
    p.x+=((line-.5)*(.45+3.2*bad)*bad+tear*16.0*sin(19.0*time)
          +sync*sync*(8.0*sin(frame*.73)+3.0*sin(cell.y*.17)))/raster.x;
    float dx=(.35+bad*2.1)*loss/raster.x;
    vec3 rgb=texture(Sampler0,p).rgb;
    vec3 left=texture(Sampler0,p-vec2(dx,0)).rgb;
    vec3 right=texture(Sampler0,p+vec2(dx,0)).rgb;
    rgb=mix(rgb,vec3(left.r,(left.g+right.g)*.5,right.b),.52*loss);
    float y=dot(rgb,vec3(.299,.587,.114));
    rgb=mix(rgb,vec3(y),bad*(.28+.56*weak));
    float grain=noise(cell+mod(vec2(frame*7.0,frame),1021.0))-.5;
    float phase=cell.x*2.095+cell.y*3.14+frame*1.61+line*4.0+grain*1.6;
    vec3 chroma=cos(phase+vec3(0,2.094,4.189));
    rgb+=bad*((.24+.33*bad)*grain+.105*(line-.5));
    rgb+=chroma*bad*bad*(.045+.13*drop+.08*grain);
    float snow=smoothstep(.88,1.0,abs(grain)*2.0);
    rgb=mix(rgb,vec3(.5+grain),clamp(tear*.72+weak*snow*.55+sync*.27,0.0,.86));
    fragColor=vec4(clamp(rgb,0.0,1.0),1.0);
}
