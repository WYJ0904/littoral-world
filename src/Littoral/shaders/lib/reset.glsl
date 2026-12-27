#include "/lib/mirrors.glsl"
#include "/lib/glazing.glsl"
layout(local_size_x=256) in;
const ivec3 workGroups = ivec3(4096,1,1);
shared uvec4 rankKey[256];
void insertKey(inout uvec4 top,uint k){
 if(k>top.x)top=uvec4(k,top.xyz);
 else if(k>top.y)top=uvec4(top.x,k,top.yz);
 else if(k>top.z)top=uvec4(top.xy,k,top.z);
 else top.w=max(top.w,k);
}
void main(){
 int i=int(gl_GlobalInvocationID.x);
 if(gl_WorkGroupID.x==0u){
  uvec4 best=uvec4(0u);
  for(int j=i;j<3072;j+=256){
   uint v=votes[j];votes[j]=0u;
   for(int k=0;k<4;k++)if(selected[k]==j)v+=v/5u;
   if(v>0u)insertKey(best,(min(1048575u,v)<<12u)|uint(j));
  }
  rankKey[i]=best;
  for(int stride=128;stride>0;stride>>=1){
   barrier();
   if(i<stride){
    uvec4 other=rankKey[i+stride];
    for(int k=0;k<4;k++)insertKey(best,other[k]);
    rankKey[i]=best;
   }
  }
  if(i==0)for(int j=0;j<4;j++)selected[j]=best[j]==0u?-1:int(best[j]&4095u);
 }
 glaze[i]=0u;
 for(int j=i;j<9437184;j+=1048576)glaze[LIGHTHEAD+j]=0u;
 for(int j=i;j<8294400;j+=1048576)reflectedTexels[j]=0xffffffffu;
}
