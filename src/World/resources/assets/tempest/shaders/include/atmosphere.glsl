layout(std140) uniform Atmosphere {
    mat4 Unproject;
    vec4 Eye;
    vec4 Event;
    vec4 Water;    // flood submitted, camera immersed, sky open to rain, flash allowed
    vec4 Size;
    vec4 Climate;  // daylight, spray fraction, funnel offset x/z in a fixed basin
    vec4 Wind;
    mat4 Project;
    ivec4 CameraCell;
    vec4 CameraOffset; // fractional x/z, absolute y
};
#define T Eye.w
#define strength Event.y
#define origin Eye.xyz
#define lightLevel Climate.x
#define spray Climate.y
