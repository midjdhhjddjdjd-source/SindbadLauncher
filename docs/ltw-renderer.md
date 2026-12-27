# LTW: the desktop-GL wrapper

`opengles3_ltw` is not our code. It is **LTW, Large Thin Wrapper**, from
MojoLauncher (https://github.com/MojoLauncher/LTW, LGPL-3.0), built from the
commit pinned in `ci/build-ltw.sh` and shipped as `libltw.so` in every ABI.

## What it does

Minecraft 1.21.5 and later, and everything in the 26.x line, speak desktop
OpenGL 3.3 core. Android only offers GLES. LTW sits in the place of `libEGL.so`:
it is loaded as the EGL provider, takes over `eglGetProcAddress`, and answers the
game's desktop GL calls by translating them, converting shaders through a vendored
Mesa `glsl_optimizer` (and virglrenderer's `vgpu_shaderconv`) into GLES shaders.
MojoLauncher has used it as their GL path since 1.21.5, and their 26.4 support
shipped together with an LTW update.

## Why we ship it

Our own `opengles3` wrapper (Krypton) is capped below 26.4. LTW is the component
that lets a phone with a modern driver draw those versions, and it slots into the
hook we already have: a renderer returns `libltw.so` from `getRendererEGL()`, the
launcher sets `POJAVEXEC_EGL` and `SDL_EGL_LIBRARY` from it, and SDL resolves GL
through it.

## What it does not do

It does not create desktop GL out of nothing. Buffer textures (`glTexBuffer`,
`glTexBufferRange`) go through only when the device is GLES 3.2 or exposes
`GL_EXT_texture_buffer`; otherwise LTW prints "Buffer textures aren't supported on
your device" once and returns without doing anything. On an emulator with
SwiftShader (GLES 3.0, no such extension) that means 26.4 still will not draw,
and it fails silently, which is worse than an error. Do not read an LTW launch on
the emulator as proof that 26.4 works on phones, or the reverse.

## Which commit is pinned, and why

`ec0e899247bf79e93159c9e63e01cad2a54449d4`, which is the tip of their master
branch as of 2026-12-22, not a commit picked for a reason beyond being the newest.
Two things about it are worth knowing:

- Their released build (justicia-h2, 2026-12-08) was assembled before the last
  week of LTW work, which added an `eglSwapBuffers` trampoline and new EGL config
  and context handling. Our pin is therefore *ahead* of what MojoLauncher ships,
  and two of those commits are marked "Untested" by their author. If a launch
  shows swap or config trouble, the first thing to try is an earlier commit from
  before 2026-12-19, not a change of ours.
- Bumping the pin is a one-line change in `ci/build-ltw.sh`; the script verifies
  the checkout matches the pin and fails otherwise, so a build can never quietly
  use a different LTW.

## Build and licence

`ci/build-ltw.sh [all|arm|arm64|x86|x86_64]` clones the pinned commit, applies
`ci/ltw-patches/*.patch`, builds `libltw.so` with the NDK for those ABIs, and copies
it into `ZalithLauncher/src/main/jniLibs/<abi>/`. CI runs it before the APK step, so
the library in a build always comes from the pinned commit. Nothing of LTW's source
lives in this repository. LGPL-3.0 obligations are attribution and notices, both in
`NOTICE.md`, plus the patch below, which is the modified library's source; the
library keeps its own embedded notice string.

## The patch we carry

One patch, `ci/ltw-patches/01-es30-subimage-unpack-state.patch`, is applied to the
pinned commit on every build. On a context below OpenGL ES 3.1, LTW's
`glTexSubImage2D` (`of_buffer_copier.c`) handed the sub-image straight to the driver
without applying the pixel-store state it stores itself (`unpack.c` swallows
`GL_UNPACK_ROW_LENGTH`, `GL_UNPACK_SKIP_PIXELS`, `GL_UNPACK_SKIP_ROWS` and replays
them only through `apply_unpack_state_to_hw`). The ES 3.1 branch four lines below
does apply it, and so does `glTexImage2D`. A glyph placed into a font atlas is
exactly a sub-image upload with a row length or skip, so on an ES 3.0 device text did
not draw at all: the 1.21.1 menu rendered its textures and not one character. With
the patch, 1.21.1 draws its full menu on a context that reports ES 3.0 (run
52114091143 on the harness rig). Nothing else changes; the ES 3.1 path is untouched.
