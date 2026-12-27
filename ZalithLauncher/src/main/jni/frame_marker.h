#ifndef SINDBAD_FRAME_MARKER_H
#define SINDBAD_FRAME_MARKER_H

/* Launch evidence the launcher can read from another process.
 *
 * The launcher cannot see the game's frames, so the judgement is made here,
 * where the frames exist, and written as files in the directory the launcher
 * passes in SINDBAD_LAUNCH_MARKERS. Only three names are written:
 *   window-created   the renderer created its window
 *   context-created  the renderer created its GL context
 *   first-frame      a frame was drawn and passed the frame standard below
 */
void frame_marker_touch(const char *name);

/* Call after every buffer swap; the first samples are cheap and only the
 * standard decides whether "first-frame" is written. width/height are the
 * current drawable size in pixels. */
void frame_marker_on_swap(int width, int height);

#endif /* SINDBAD_FRAME_MARKER_H */
