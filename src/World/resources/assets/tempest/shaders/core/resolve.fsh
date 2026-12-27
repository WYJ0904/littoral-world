#version 330
#extension GL_ARB_separate_shader_objects : require
#include <tempest:common.glsl>
uniform sampler2D Scene;
uniform sampler2D Cloud;

float bolt(vec3 rd,float depth){
    vec2 b=strike();
    vec2 n=normalize(origin.xz-b+vec2(.001));
    float t=dot(b-origin.xz,n)/min(-.0001,dot(rd.xz,n));
    if(t<0.||t>depth+.25)return 0.;
    vec3 p=origin+rd*t;
    if(p.y< -13.||p.y>98.)return 0.;
    float x=dot(p.xz-b,vec2(-n.y,n.x));
    float k=floor(T/4.2)*8.;
    float y=p.y;
    float j=14.*(noise(vec2(y*.058,k))-.5)+4.*(noise(vec2(y*.42,k))-.5)+1.4*(noise(vec2(y*1.5,k))-.5);
    float d=abs(x-j);
    float l=exp(-d*7.)*3.+exp(-d*1.2)*.83+exp(-d*.18)*.26;
    for(int i=0;i<4;i++){
        float h=19.+float(i)*12.-y;
        if(h>0. && h<19.){
            float branch=x-j+h*(mod(float(i),2.)-.5)*1.45+(noise(vec2(y*.73,k+6.))-.5)*min(h,6.);
            l+=exp(-abs(branch)*6.)*(1.-h/19.);
        }
    }
    return l*(1.-smoothstep(53.,87.,y));
}
float streak(vec2 uv,float seed,float aspect){
    vec2 id=floor(uv);
    vec2 v=fract(uv);
    float h=hash(id+seed);
    float x=abs(v.x-.10-h*.80);
    float u=hash(id.yx+seed+47.);
    v.y+=(u-.5)*.34;
    return (1.-smoothstep(.0,aspect,x))*(1.-smoothstep(0.,.13+u*.22,abs(v.y-.5)))*step(.65,u);
}
// Intersect the view ray with three rotating shells, then tumble chipped earth in each cell.
float chips(vec3 rd,float depth){
    float hit=0.;
    vec3 eye=origin-vec3(Climate.z,0.,Climate.w);
    for(int i=0;i<3;i++){
        float layer=float(i);
        float radius=9.+layer*5.;
        float b=dot(eye.xz,rd.xz),a=dot(rd.xz,rd.xz);
        float det=b*b-a*(dot(eye.xz,eye.xz)-radius*radius);
        if(det<=0.)continue;
        float t=(-b-sqrt(det))/max(.0001,a);
        if(t<=0. || t>depth)continue;
        vec3 p=eye+t*rd;
        if(p.y< -3. || p.y>46.)continue;
        float angle=atan(p.z,p.x)+T*(1.3-layer*.24);
        vec2 grid=vec2(angle*(12.+layer*3.)/3.14159,(p.y-T*(4.-layer*.6))*.29);
        grid.x+=sin(grid.y*2.+layer)*.34;
        vec2 id=floor(grid);
        float h=hash(id+layer);
        vec2 v=fract(grid)-.5+vec2(.18*sin(h*80.+T),.19*cos(h*24.+T*2.));
        float rot=T*(h*10.+2.)+id.y;
        v=mat2(cos(rot),-sin(rot),sin(rot),cos(rot))*v;
        float shape=max(abs(v.x),abs(v.y)*1.63);
        float chip=(1.-smoothstep(.024+h*.073,.056+h*.073,shape))*step(.32,h);
        hit=max(hit,chip*(1.-smoothstep(9.,39.,p.y+layer*4.)));
    }
    return hit;
}
// Bilinear interpolation alone leaks the low-resolution sky into nearby silhouettes.
// Reweight the four taps only at depth discontinuities.
vec4 edgeCloud(float depth){
    vec2 res=vec2(textureSize(Cloud,0));
    vec2 ij=texCoord*res-.5;
    vec2 frac=fract(ij);
    vec4 sum=vec4(0.);
    float norm=0.;
    for(int i=0;i<4;i++){
        vec2 c=vec2(i%2,i/2);
        vec2 p=(floor(ij)+c+.5)/res;
        float z=texture(Depth,p).r;
        #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
        z=2.*z-1.;
        #endif
        vec4 v=Unproject*vec4(p*2.-1.,z,1.);
        float tap=min(450.,length(v.xyz)/max(.00001,abs(v.w)));
        vec2 b=mix(1.-frac,frac,c);
        float diff=abs(depth-tap)/max(1.,depth*.065);
        float w=b.x*b.y/(1.+diff*diff);
        sum+=texture(Cloud,p)*w;
        norm+=w;
    }
    // A very thin occluder may have no matching tap. Prefer its true scene colour.
    return sum/max(.028,norm);
}
void main(){
    vec3 scene=clamp(texture(Scene,texCoord).rgb,vec3(.0),vec3(1.));
    float depth;
    vec3 rd=ray(depth);
    int mode=weatherMode();
    if(Water.y>.5){
        // Both the bed and the first exit from the flooded volume bound attenuation.
        float absorb=1.-exp(-depth*.118);
        vec3 fog=vec3(.042,.26,.295)*(.57+.43*lightLevel);
        scene=mix(scene*vec3(.62,.91,.96),fog,absorb);
    }
    if(mode==7){fragColor=vec4(scene,1.);return;}
    vec4 cloud=edgeCloud(depth);
    vec2 uv=(texCoord-.5)*vec2(Size.x/Size.y,1.);
    vec3 col=scene;
    if(mode==5){
        col=col*vec3(.74,.83,.93)*(1.-cloud.a)+cloud.rgb;
        float snow=0.;
        for(int i=0;i<4;i++){
            float s=1.+float(i)*.76;
            vec2 p=(uv+vec2(.32,-.19)*T/s)*vec2(126.,144.)/s;
            p.x+=sin(p.y*.3+T)*.29;
            vec2 id=floor(p);
            float h=hash(id+s);
            vec2 d=(fract(p)-.18-.64*vec2(h,hash(id+13.)))*vec2(.86,1.25);
            snow+=(1.-smoothstep(.01,.115,length(d)))*smoothstep(.38,.75,h)*smoothstep(.4,s*2.,depth);
        }
        col+=vec3(.78,.87,.98)*snow*Water.z*(.31+.4*lightLevel);
    }else if(mode==3){
        col=col*vec3(1.,.83,.67)*(1.-cloud.a)+cloud.rgb;
        float grit=0.;
        for(int i=0;i<4;i++){
            float s=1.+float(i)*.68;
            vec2 p=uv.yx*vec2(367.,37.)/s;
            p.x+=sin(uv.x*9.+T*2.)*1.8-uv.x*23.;
            p.y-=T*(6.+s*2.6);
            p.y+=hash(vec2(floor(p.x),s))*6.;
            grit+=streak(p,s,.27)*smoothstep(1.,8.,depth)*.135;
        }
        col+=vec3(1.,.77,.45)*grit*Water.z;
        col+=dustTint()*(fbm(vec2(uv.x*3.-T*1.4,uv.y*11.+sin(uv.x*5.+T)))-.5)*.24*Water.z;
    }else{
        bool thunder=mode==2 || mode==4;
        float f=thunder?flash():0.;
        float haze=1.-exp(-depth*(thunder?.0058:.0034));
        col*=vec3(.68,.76,.825);
        vec3 mist=(vec3(.32,.42,.51)+vec3(.21,.18,.12)*sat(-rd.x))*(.27+.73*lightLevel);
        col=mix(col,mist,haze*.81);
        col=col*(1.-cloud.a)+cloud.rgb;
        col+=vec3(.09,.044,.012)*pow(sat(1.-abs(rd.y)*4.),4.)*haze*(.55-rd.x*.44);
        if(thunder){
            float l=bolt(rd,depth);
            col+=vec3(.57,.73,1.)*(l*min(1.,f*3.3)+f*.07);
        }
        if(hasVortex())col=mix(col,mix(vec3(.11,.096,.072),vec3(.58,.66,.71),spray),chips(rd,depth)*mix(.58,.14,spray));
        float rain=0.;
        for(int i=0;i<4;i++){
            float s=1.+float(i)*.68;
            vec2 p=uv*vec2(370.,32.)/s;
            p.x+=uv.y*(118.+9.*sin(T*1.6))/s;
            p.y+=T*(10.+s*1.8);
            p.y+=hash(vec2(floor(p.x),s))*7.;
            rain+=streak(p,s,.23)*smoothstep(1.,6.*s,depth);
        }
        col+=vec3(.67,.79,.93)*rain*Water.z*(thunder?.096:.017)*(.47+.53*lightLevel);
    }
    fragColor=vec4(mix(scene,col,smoothstep(.0,.92,strength)),1.);
}
