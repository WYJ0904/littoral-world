// 128 x 64 x 128 labels, then a variable-length list per light-space texel.
// Header addresses are one-based. A zero head is always an empty list.
layout(std430,binding=2) buffer Glazing {
 uint usedNodes;
 uint glaze[];
};
#define LIGHTHEAD 1048576
#define LISTSTART 10485760
int paneIndex(ivec3 b){
 b+=ivec3(64,32,64);
 if(any(lessThan(b,ivec3(0)))||any(greaterThanEqual(b,ivec3(128,64,128))))return -1;
 return b.x+b.y*128+b.z*8192;
}
vec3 transmission(int kind,vec3 colour){
 if(kind==60||kind==80)return vec3(.97,.989,.985);
 if(kind==77)return vec3(.071,.058,.095);
 return mix(vec3(.15),clamp(colour,0.,1.),.82);
}
