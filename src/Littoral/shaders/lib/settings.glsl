// Littoral | shader options
#define SHADOW_TAPS 16 // [1 5 9 16]
#define GRID_STEPS 32 // [0 12 20 32]
#define SSR_STEPS 40 // [0 10 16 24 40]
#define AIR_STEPS 16 // [0 5 10 16]
#define CLOUD_STEPS 36 // [0 7 14 22 36]
#define AO_TAPS 12 // [0 4 8 12]
#define INDIRECT_GAIN 1.00 // [0.00 0.50 0.75 1.00 1.25 1.50]
#define BOUNCE_TAPS 20 // [0 6 12 20]
#define EXPOSURE 1.00 // [0.65 0.80 0.90 1.00 1.10 1.25 1.40]
#define BLOOM_GAIN 0.16 // [0.00 0.08 0.16 0.24 0.32]
#define WAVE_GAIN 1.00 // [0.00 0.50 0.75 1.00 1.25 1.50]
#define WET_GAIN 1.00 // [0.00 0.50 0.75 1.00 1.25]
#define SURFACE_NORMAL 0.75 // [0.00 0.50 0.75 1.00 1.20 1.40 1.60]
#define SURFACE_PARALLAX 0 // [0 50 75 100]
#define HAND_GAIN 1.00 // [0.00 0.50 1.00 1.50 2.00]
#define WIND_GAIN 1.00 // [0.00 0.50 1.00 1.50]
#define FOG_GAIN 1.00 // [0.50 0.75 1.00 1.25 1.50]
#define ENTITY_REFLECTIONS
#define TEMPORAL_AA
#define EDGE_AA
#define ADAPT_EYE
#define CAUSTICS
#define HEAT_HAZE
const int shadowMapResolution = 3072; // [1024 1536 2048 3072]
const float shadowDistance = 112.0;
const float sunPathRotation = -26.0;
const float wetnessHalflife = 9.0;
const float drynessHalflife = 38.0;
const float eyeBrightnessHalflife = 12.0;
const float ambientOcclusionLevel = 0.65;
const bool shadowtex0Nearest = true;
const bool shadowtex1Nearest = true;
