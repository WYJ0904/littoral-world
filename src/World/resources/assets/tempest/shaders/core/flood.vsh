#version 330
#extension GL_ARB_separate_shader_objects : require
#include <tempest:atmosphere.glsl>

layout(location=0) in ivec2 Cell;
layout(location=1) in vec4 Heights;
layout(location=2) in vec4 Current;
layout(location=3) in vec4 GradientX;
layout(location=4) in vec4 GradientZ;
layout(location=0) out vec3 relativePosition;
layout(location=1) flat out vec4 waterData;
layout(location=2) out vec3 surfaceNormal;

// NW, NE, SW, SE. The two repeated indices bridge the two strip rows with degenerate triangles.
// Each subquad uses the NE-SW diagonal, exactly as in Snapshot.point().
const int nodes[14]=int[14](0,3,1,4,2,5,5,3,3,6,4,7,5,8);
float bilinear(vec4 h,vec2 uv){
    return mix(mix(h.x,h.y,uv.x),mix(h.z,h.w,uv.x),uv.y);
}
void main(){
    int node=nodes[gl_VertexIndex];
    vec2 corner=.5*vec2(node%3,node/3);
    int side=int(Current.w);
    vec2 cell=vec2(Cell-CameraCell.xy);
    vec2 p=cell+corner;
    float y=bilinear(Heights,corner);
    if(side==0){
        surfaceNormal=vec3(-2.*bilinear(GradientX,corner),1.,-2.*bilinear(GradientZ,corner));
    }else if(side<=2){
        p=cell+vec2(float(side-1),corner.x);
        surfaceNormal=vec3(side==1?-1.:1.,0.,0.);
    }else{
        p=cell+vec2(corner.x,float(side-3));
        surfaceNormal=vec3(0.,0.,side==3?-1.:1.);
    }
    // Subtract integer block coordinates before conversion, even near the world border.
    relativePosition=vec3(p.x,y,p.y)-CameraOffset.xyz;
    waterData=Current;
    gl_Position=Project*vec4(relativePosition,1.);
}
