#ifndef FRAME_TIMES_H
#define FRAME_TIMES_H
/* Records one monotonic timestamp per swapped frame into the file named by
 * SINDBAD_FRAME_TIMES. Off unless that variable is set, so a normal build never
 * touches the disk. Used by the CI harness to get an FPS series and a 1% low. */
void frame_times_on_swap(void);
#endif
