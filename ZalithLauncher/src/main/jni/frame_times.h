#ifndef FRAME_TIMES_H
#define FRAME_TIMES_H
/* One call per swapped frame. Always cheap: it keeps a running count and the total time
 * spent, which the ADPF hint session reports to the platform, and it writes a timestamp
 * line to the file named by SINDBAD_FRAME_TIMES when the harness asks for one. */
void frame_times_on_swap(void);
#endif
