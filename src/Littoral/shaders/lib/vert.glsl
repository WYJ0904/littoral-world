#include "/lib/math.glsl"
#include "/lib/motion.glsl"
#if defined(TERRAIN) || defined(SHADOW)
attribute vec4 mc_Entity;
attribute vec2 mc_midTexCoord;
#endif
#ifdef SHADOW
#include "/lib/grid.glsl"
#include "/lib/glazing.glsl"
attribute vec4 at_midBlock;
uniform sampler2D gtexture;
uniform int entityId,blockEntityId;
uniform mat4 shadowModelViewInverse,shadowModelView;
#endif
#ifdef ENTITY
uniform int entityId;
#endif
#ifdef BLOCK_ENTITY
uniform int blockEntityId;
#endif
#if defined(SHADOW) || defined(TRANSPARENT)
flat out int glassKind;
flat out vec2 centreUV;
#endif
out vec2 tex,lightmap;
out vec4 tint;
out vec3 rel,normalW;
#ifdef TRANSPARENT
out vec3 restNormal;
#endif
flat out int mid;
#if SURFACE_PARALLAX > 0 && defined(TERRAIN) && !defined(TRANSPARENT) && !defined(SHADOW)
flat out vec4 quadUV;
#endif
void main(){
 tex=(gl_TextureMatrix[0]*gl_MultiTexCoord0).xy;
#if SURFACE_PARALLAX > 0 && defined(TERRAIN) && !defined(TRANSPARENT) && !defined(SHADOW)
 vec2 centre=(gl_TextureMatrix[0]*vec4(mc_midTexCoord,0.,1.)).xy;
 quadUV=vec4(centre,abs(tex-centre));
#endif
 lightmap=clamp((gl_MultiTexCoord1.xy-8.)/240.,0.,1.);
 tint=gl_Color;
 mid=0;
 vec4 v=gl_ModelViewMatrix*gl_Vertex;
#ifdef SHADOW
 mat4 inv=shadowModelViewInverse;
#else
 mat4 inv=gbufferModelViewInverse;
#endif
 rel=(inv*v).xyz;
 normalW=mat3(inv)*gl_NormalMatrix*gl_Normal;
#ifdef TRANSPARENT
 restNormal=normalW;
#endif
#if defined(TERRAIN) || defined(SHADOW)
 mid=int(mc_Entity.x+.5);
#if defined(SHADOW) || defined(TRANSPARENT)
 glassKind=mid;
 centreUV=mc_midTexCoord;
#endif
 if(mid>=60&&mid<=96)mid=(mid==60||mid==80)?2:3;
 rel=wind(rel,mid,step(tex.y,mc_midTexCoord.y));
 if(mid==1)rel=waveVertex(rel,normalW);
#elif defined(ENTITY)
 mid=entityId;
#elif defined(BLOCK_ENTITY)
 mid=blockEntityId;
#endif
#ifdef SHADOW
 // Use undisplaced block centres. Plant motion must not move an occluder.
 vec3 centre=(inv*v).xyz+fract(cameraPosition)+at_midBlock.xyz/64.;
 ivec3 block=ivec3(floor(centre));
 ivec3 b=block+origin;
 bool terrain=dot(abs(at_midBlock.xyz),vec3(1.))>.001;
 if(terrain&&(mid==2||mid==3)){
  int loc=paneIndex(block);
  if(loc>=0)atomicMax(glaze[loc],uint(glassKind));
 }
 if(terrain&&mid==1){
  ivec2 column=block.xz+64;
  if(all(greaterThanEqual(column,ivec2(0)))&&all(lessThan(column,ivec2(128))))
   atomicMax(waterTop[column.x+128*column.y],uint(max(0,block.y+512)));
 }else if(terrain&&mid!=10&&mid!=12&&mid!=14){
  ivec2 column=block.xz+64;
  if(all(greaterThanEqual(column,ivec2(0)))&&all(lessThan(column,ivec2(128)))&&mid<40)
   atomicMax(roof[column.x+128*column.y],uint(max(0,block.y+512)));
  if(isEyeInWater==1&&normalW.y>.72&&block.y<0&&block.y>=-79&&mid!=2&&mid!=3&&mid!=11
     &&all(greaterThanEqual(column,ivec2(0)))&&all(lessThan(column,ivec2(128)))){
   vec3 bed=textureLod(gtexture,mc_midTexCoord,3.).rgb*gl_Color.rgb;
   atomicMax(seabed[column.x+128*column.y],(uint(block.y+80)<<24u)|packUnorm4x8(vec4(lin(bed),0.)));
  }
  if(insideGrid(b)){
   uint k=uint(clamp(mid,1,49));
   vec3 texel=textureLod(gtexture,mc_midTexCoord,3.).rgb*gl_Color.rgb;
   atomicMax(cell[indexOf(b)],(k<<24u)|packUnorm4x8(vec4(lin(texel),0.)));
  }
 }else if(!terrain&&insideGrid(b)){
  int id=entityId==47||blockEntityId==47?47:entityId;
  if(id==42||id==44||id==47)atomicMax(cell[indexOf(b)],uint(id)<<24u);
 }
#ifdef END
 gl_Position=vec4(endClip(rel),1.);
#else
 gl_Position=gl_ProjectionMatrix*shadowModelView*vec4(rel,1.);
#endif
 gl_Position.xyz=warpShadow(gl_Position.xyz);
#elif defined(TERRAIN)
 gl_Position=gl_ProjectionMatrix*gbufferModelView*vec4(rel,1.);
#else
 gl_Position=gl_ProjectionMatrix*v;
#endif
#ifndef SHADOW
 gl_Position.xy+=jitter()*(2.*gl_Position.w);
#endif
}
