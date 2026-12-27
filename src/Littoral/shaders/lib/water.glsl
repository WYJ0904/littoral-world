// Surface slopes in metres. Short waves are filtered with distance.
// Two staggered samples keep the advection distance bounded when slope
// changes across triangles. At each wrap its contribution is zero.
float currentNoise(vec2 pos,vec2 drift,float time){
 vec2 cycle=fract(vec2(time,time+.5));
 float a=noise2(pos-drift*(cycle.x-.5));
 float b=noise2(pos-drift*(cycle.y-.5));
 return mix(a,b,smoothstep(.0,.5,abs(cycle.x-.5)));
}
vec2 ripple(vec2 p){
 vec2 cell=floor(p),f=fract(p)-.5;
 float seed=hash21(cell);
 vec2 d=f-.46*(vec2(seed,hash21(cell+17.))-.5);
 float t=fract(frameTimeCounter*1.27+seed*13.);
 float r=length(d),a=r-.38*t;
 return d/max(.008,r)*sin(95.*a)*exp(-145.*a*a)*(1.-t)*(1.-smoothstep(.29,.49,r));
}
vec2 drops(vec2 p){return rain()*(ripple(p*1.54)+ripple(p*2.07+32.));}
vec2 seaSlope(vec2 p,float d){
 float t=frameTimeCounter;
 vec2 drift=p*.106+vec2(.027,-.033)*t;
 vec2 bend=vec2(noise2(drift),noise2(drift.yx+4.7));
 vec2 chop=textureLod(weatherVolume,vec3(p*vec2(.029,.017),t*.012),0.).ra-.5;
 vec2 a0=p+(bend-.5)*4.6+chop*1.7;
 vec2 s=vec2(.048,.021)*cos(dot(a0,vec2(.92,.33))+1.34*t)
       +vec2(-.016,.029)*cos(dot(a0,vec2(-.91,1.92))-1.61*t)
       +vec2(.019,-.031)*cos(dot(p,vec2(.37,-.55))-.84*t+bend.x*3.);
 s*=1.-.94*smoothstep(26.,99.,d);
 s+=(bend-.5)*.057;
 // Long cross swell prevents the parallel bands of the two short trains.
 s+=vec2(-.022,.015)*sin(dot(a0,vec2(-.37,.23))+.69*t+bend.y*2.3)
   +vec2(.009,.015)*cos(dot(a0,vec2(.26,.47))-.93*t+bend.x*2.7);
 s+=chop*.102;
 s*=1.-.87*smoothstep(41.,145.,d);
 float fine=1.-smoothstep(14.,73.,d);
 vec2 q=p+vec2(.42,-.21)*t+chop*.31;
 float a=noise2(q*2.8);
 s+=fine*vec2(.03,.04)*sin(dot(q,vec2(5.1,6.7))+a*4.);
 s+=fine*(vec2(noise2(q*2.8+.16),noise2(q.yx*2.8-.2))-.5)*.082;
 if(rain()>.01&&fine>.01)s+=fine*.16*drops(p);
 return s*WAVE_GAIN;
}
float focus(vec2 p){
 float t=frameTimeCounter;
 vec2 warp=vec2(noise2(.85*p+.16*t),noise2(.71*p.yx-.13*t))-.5;
 vec2 q=p+.8*warp;
 float a=sin(dot(q,vec2(3.31,1.2))+t*.98)+.68*cos(q.y*5.1-t*.91);
 float b=sin(dot(q,vec2(-2.9,3.1))-.76*t)+.56*sin(q.x*5.7+t*.69);
 return .67*exp(-6.6*abs(a+b*.63))+.39*exp(-8.6*abs(b-a*.34));
}
vec2 projectSun(vec3 w){
 vec3 l=keyDir();
 return w.xz-l.xz*(w.y-63.)/max(.43,l.y);
}
vec3 waterPath(vec3 c,float d,float sk,vec3 tint){
 vec3 tr=exp(-vec3(.166,.064,.042)*d);
 vec3 shelf=vec3(.014,.214,.274);
 vec3 deep=vec3(.006,.077,.151);
 vec3 scatter=mix(mix(shelf,tint,.13),deep,smoothstep(6.,34.,d));
 scatter*=.044+sk*(.124+.91*day())*(1.-.38*rain());
 return c*tr+scatter*(1.-tr);
}
