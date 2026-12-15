// The stereo picture as one two view projection layer, for a runtime that
// stops blending passthrough under per eye layers: when that is done, which
// part of the side by side image each eye is shown, the surface each eye
// draws it on, and how big the pass draws. Plain arithmetic over values
// handed in, no GL, no OpenXR calls and no context, so the host tests reach
// all of it.

#ifndef XR_VIDEOPROJ_H
#define XR_VIDEOPROJ_H

#include "xr_math.h"

// Whether a runtime gets the projection layer at all. Android XR shows a frame
// with a LEFT and a RIGHT layer in it without the passthrough blend, quads and
// cylinders alike, with xrEndFrame succeeding (#18). Every other runtime
// blends the per eye layers and keeps them.
int videoProjRuntime(const char* runtimeName);

// Whether a frame takes it: the session's gate, passthrough on, and a stereo
// picture drawn as two eyes. Exactly the frames that would otherwise put up a
// LEFT and a RIGHT layer.
int videoProjRoute(int gate, int passthrough, int stereo, int eyes);

// The part of the side by side image one eye is shown, as x and width in
// texels: its own half, the other half with the eyes swapped, or the left half
// alone when one flat picture goes to both eyes. A stereo chain comes in by
// inset texels at both ends. The projection route keeps each half in a texture
// of its own, and x / videoWidth says which.
void videoEyeRect(int videoWidth, int stereo, int eyes, int eyeSwap, int inset, int eye,
                  int* outX, int* outW);

// A curved picture is drawn as a strip of this many flat pieces. Wrapped a
// full turn round the viewer at 2.5 m each piece's middle sits 3 mm inside the
// arc, and on any usual curve a fraction of a millimetre.
#define VIDEO_PROJ_SEGMENTS 64
// Position in the layer's space, then texture coordinate
#define VIDEO_PROJ_VERTEX_FLOATS 5
#define VIDEO_PROJ_MAX_VERTICES (2 * (VIDEO_PROJ_SEGMENTS + 1))

// The picture's surface as a triangle strip, where the quad or the cylinder
// layer would have put it: flat at the screen pose, or on the cylinder of that
// radius at screenPoint's angle and fit. Texture s runs s0 to s1 left to
// right and t from 1 at the top to 0 at the bottom, since GL rows run up the
// image. Fills out with up to VIDEO_PROJ_MAX_VERTICES vertices and returns
// how many.
int videoProjSurface(XrPosef screen, float width, float height, float radius, int curved,
                     float s0, float s1, float* out);

// The pass's eye image as a percent of the runtime's recommended size. Bigger
// than the room's, since it carries a picture several times wider than the
// part of the eye it covers. Debug builds can move it within the bounds.
#define VIDEO_PROJ_EYE_PERCENT 140
#define VIDEO_PROJ_EYE_PERCENT_MIN 50
#define VIDEO_PROJ_EYE_PERCENT_MAX 300

// The size of the pass's eye image: the recommended size scaled by percent,
// both sides by the same amount, brought down until neither passes the
// runtime's max (0 for none), and never below the room's eye size. A runtime
// that recommends nothing gets the room's.
void videoProjEyeSize(int recW, int recH, int maxW, int maxH, int roomW, int roomH,
                      int percent, int* outW, int* outH);

// How many levels a full mip chain of a w by h texture has
int videoProjMipLevels(int w, int h);

#endif
