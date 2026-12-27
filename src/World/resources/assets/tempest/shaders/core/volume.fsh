#version 330
#extension GL_ARB_separate_shader_objects : require
#include <tempest:common.glsl>

float n3(vec3 p){
    float z=floor(p.y),u=fract(p.y);
    vec2 q=p.xz+vec2(31.,17.)*z;
    return mix(noise(q),noise(q+vec2(31.,17.)),u*u*(3.-2.*u));
}
float clouds(vec3 p){
    p.xz-=Wind.xy*T*3.7;
    p.y*=1.55;
    vec3 q=p*.026;
    float f=n3(q)*.52;
    q=q*2.05+12.;f+=n3(q)*.28;
    q=q*2.13+T*.035;f+=n3(q)*.14;
    return f+.06*n3(q*2.12);
}
vec2 center(float h){
    return vec2(8.*h*h+3.3*sin(h*5.+T*.43)*h,5.*sin(h*3.-T*.36)*h);
}
float funnel(vec3 p,out vec3 c){
    c=vec3(0.);
    float h=sat((p.y+3.)/79.);
    vec2 v=p.xz-center(h);
    float d=length(v);
    float radius=4.2+5.*h+22.*h*h*h*h+2.*sin(h*3.14);
    float skirt=exp(-max(0.,p.y)*.14);
    if(d>radius*1.85+skirt*20.||p.y< -12.)return 0.;
    float a=atan(v.y,v.x)+T*(1.5-h*.61)+h*6.;
    vec2 spiral=vec2(cos(a),sin(a));
    vec2 q=vec2(dot(spiral,vec2(1.5,-.7))*1.7+h*5.,h*13.-T*1.95);
    float f=fbm(q+vec2(d*.11,T*.2));
    float r=d/radius+(f-.5)*.67;
    float body=1.-smoothstep(.66,1.24,r);
    float threads=(1.-smoothstep(.8,1.56,r))*smoothstep(.46,.78,fbm(q*vec2(3.,1.9)+v*.05));
    float ground=skirt*(1.-smoothstep(6.,26.,d+f*10.));
    float light=sat(.40-.35*v.x/max(d,1.)+.8*(f-.5));
    c=mix(vec3(.054,.068,.089),vec3(.48,.55,.61),light*light+.16*h);
    vec3 base=mix(vec3(.41,.313,.228),vec3(.46,.59,.64),spray);
    c=mix(c,base*(.55+f),sat(ground*1.8));
    return (.255*body+threads*.19+.131*ground)*smoothstep(-12.,-2.,p.y);
}
void main(){
    float depth;
    vec3 rd=ray(depth);
    int mode=weatherMode();
    float jitter=hash(floor(gl_FragCoord.xy));
    vec4 outC=vec4(0);
    if(mode==3 || mode==5){
        float dist=min(depth,220.);
        int count=8+int(Event.z)*5;
        float ds=dist/float(count);
        for(int i=0;i<count;i++){
            float t=(float(i)+jitter)*ds;
            vec3 p=origin+rd*t;
            vec2 wind=p.xz-Wind.xy*12.6*T;
            float f=fbm(vec2(wind.x*.028+wind.y*.032,p.y*.072+wind.y*.018)+T*.13);
            float wall=1.-smoothstep(-7.,18.,p.y-6.-f*21.);
            float layer=(.14+wall*1.24)*(.28+1.5*f*f)*(.7+sat(Event.w*.45));
            float a=1.-exp(-.014*layer*strength*ds);
            vec3 dust=dustTint()*(.64+.45*f+.22*rd.y+.12*rd.x)*(.30+.70*lightLevel);
            if(mode==5){
                a=1.-exp(-.028*(.45+f*1.1)*strength*ds);
                dust=vec3(.73,.84,.94)*(.71+.29*f+.12*rd.y)*(.30+.70*lightLevel);
            }
            outC+=(1.-outC.a)*vec4(dust,1.)*a;
        }
    }else{
        float f=(mode==2 || mode==4)?flash():0.;
        float t=.4;
        int steps=32+int(Event.z)*20;
        float ds=300./float(steps);
        t+=ds*jitter*.42;
        for(int i=0;i<125;i++){
            if(t>=min(depth,330.)||outC.a>.995)break;
            vec3 p=origin+rd*t;
            vec3 core=p-vec3(Climate.z,0.,Climate.w);
            float radial=length(core.xz);
            float dt=ds;
            vec3 color=vec3(0);
            float density=0.;
            if(hasVortex() && p.y<86. && radial<62.){
                dt=min(ds,.93+max(0.,radial-12.)*.07);
                density=funnel(core,color);
            }
            if(p.y>24. && p.y<170.){
                float base=hasVortex()?68.:54.;
                float shelf=hasVortex()?exp(-radial*.025)*12.:14.*exp(-abs(radial-72.)*.05);
                float n=clouds(p);
                float lo=base-shelf+(n-.5)*53.;
                float mass=smoothstep(-3.,14.,p.y-lo)*(1.-smoothstep(116.,168.,p.y));
                float rho=mass*(.042+.11*(1.-n));
                float lum=sat(.48+(n-.5)*1.85-(p.y-lo)*.015-rd.x*.22);
                vec3 sky=mix(vec3(.065,.081,.119),vec3(.55,.63,.71),lum*lum+.08);
                sky+=vec3(.51,.65,1.)*f*exp(-length(p.xz-strike())*.024)*2.;
                color=mix(color,sky,rho/max(.0001,rho+density));
                density+=rho;
            }
            if((mode==2 || mode==4) && p.y<62. && radial>22.){
                float shaft=smoothstep(.38,.76,noise((p.xz-Wind.xy*T*3.2+vec2(p.y*.35,0))*.031));
                float rain=.006*shaft;
                color=mix(color,vec3(.32,.41,.49)+f*.34,rain/max(.0001,rain+density));
                density+=rain;
            }
            color*=mix(.31,1.,lightLevel)+.18*f*(1.-lightLevel);
            float a=1.-exp(-density*min(dt,depth-t));
            outC+=(1.-outC.a)*vec4(color,1.)*a;
            t+=dt;
        }
    }
    if(hasVortex()){
        // Storm clouds have limited chroma even in bright backlight.
        outC.b=min(outC.b,outC.g+.15);
        outC.r=min(outC.r,outC.g+.21);
    }
    fragColor=outC;
}
