// The previous frame nominates mirror planes, never image content.
// Absolute plane keys wrap every 64 blocks. Planes beyond 24 blocks are excluded.
layout(std430,binding=1) buffer MirrorStore {
 uint votes[3072];
 int selected[4];
 uint reflectedTexels[];
};
const ivec2 captureSize=ivec2(1920,1080);
const int captureStride=2073600;
#ifndef CLEAR_GRID
int planeCode(int axis,float offset){
 float local=mod(cameraPosition[axis],64.)+offset;
 return 1024*axis+(int(floor(local*16.+.5))&1023);
}
float planeDistance(int code){
 int axis=code>>10;
 return mod(float(code&1023)/16.-mod(cameraPosition[axis],64.)+32.,64.)-32.;
}
#endif
