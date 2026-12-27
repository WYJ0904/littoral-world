#version 330
#extension GL_ARB_separate_shader_objects : require
#define FLOOD_MESH
#include <tempest:common.glsl>

uniform sampler2D Scene;
layout(location=0) in vec3 relativePosition;
layout(location=1) flat in vec4 waterData;
layout(location=2) in vec3 surfaceNormal;

void main(){
    ivec2 pixel=ivec2(gl_FragCoord.xy);
    vec3 behind=texelFetch(Scene,pixel,0).rgb;
    float z=texelFetch(Depth,pixel,0).r;
    #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    z=2.*z-1.;
    #endif
    vec4 ground=Unproject*vec4(gl_FragCoord.xy*Size.zw*2.-1.,z,1.);
    float dist=length(relativePosition);
    float thickness=max(0.,length(ground.xyz)/max(.000001,abs(ground.w))-dist);
    vec3 rd=relativePosition/max(.0001,dist);
    vec3 normal=normalize(surfaceNormal);
    float side=step(.5,waterData.w);
    float slope=1.-normal.y;

    // Short overlapping current phases carry foam downstream. Only the shared mesh moves the surface.
    vec2 flow=waterData.xy*20.;
    float speed=length(flow);
    vec2 p=relativePosition.xz+origin.xz;
    vec2 wind=Wind.xy;
    vec2 across=vec2(-wind.y,wind.x);
    vec2 uv=vec2(dot(p,wind),dot(p,across));
    if(side>.5)uv=vec2(p.x+p.y,relativePosition.y+origin.y+T*1.8);
    vec2 phase=fract(vec2(T*.74,T*.74+.5));
    vec2 drift=vec2(dot(flow,wind),dot(flow,across))/(1.+speed*.54);
    float wave=noise(uv*vec2(.27,.48)-vec2(T*.38,T*.05));
    vec2 q=uv+vec2(wave*.37-T*.21,wave*.23);
    float a=noise((q-drift*(phase.x-.5))*vec2(2.6,1.3));
    float b=noise((q-drift*(phase.y-.5))*vec2(2.6,1.3));
    float ripple=mix(a,b,abs(phase.x*2.-1.));
    float detail=1.-smoothstep(23.,124.,dist);
    float turbulence=smoothstep(.4,4.,speed+side*1.8+slope*5.);
    float swell=sin(dot(uv,vec2(4.2,1.4))-T*3.8+1.7*wave);
    vec2 chop=wind*(.055*swell+.27*(ripple-.5))+across*(.21*(wave-.5)+.044*sin(uv.y*8.+T*2.));
    normal=normalize(normal+vec3(chop.x,0.,chop.y)*detail*(.72+.71*turbulence));

    float facing=clamp(abs(dot(rd,normal)),0.,1.);
    vec3 reflected=reflect(rd,normal);
    float daylight=.42+.58*lightLevel;
    vec3 sky=mix(vec3(.62,.73,.80),vec3(.27,.43,.56),smoothstep(-.03,.65,reflected.y));
    float gleam=pow(sat(dot(reflected,normalize(vec3(-.58,.46,.64)))),42.);
    float sheen=pow(1.-facing,4.);
    sky+=vec3(.62,.72,.76)*gleam+.065*swell*detail;
    vec3 body=mix(vec3(.09,.37,.40),vec3(.025,.177,.205),1.-exp(-thickness*.63));
    body*=.81+.35*wave+.14*ripple*detail;
    float shoal=1.-smoothstep(.07,.75,thickness);
    float froth=smoothstep(.59,.84,.77*ripple+.23*wave)*detail;
    float foam=froth*(.13+.51*turbulence+.56*shoal)+.08*side;
    vec3 water=mix(body,sky,sat(.13+.71*sheen+.16*gleam));
    water=mix(water,vec3(.76,.86,.89),min(.86,foam));
    water*=daylight;
    water+=vec3(.11,.15,.20)*flash()*strength;
    water+=.055*behind;
    float opacity=.38+.43*(1.-exp(-thickness*.53))+.19*sheen;
    opacity*=.78+.22*smoothstep(.016,.48,waterData.z);
    if(Water.y>.5){
        // Near-normal rays see daylight through the surface. Grazing rays reflect the water below.
        float window=smoothstep(.56,.71,facing);
        water=mix(vec3(.035,.225,.265),sky,window)*daylight;
        opacity=mix(.79,.16,window);
    }
    fragColor=vec4(mix(behind,water,min(.96,opacity)),1.);
}
