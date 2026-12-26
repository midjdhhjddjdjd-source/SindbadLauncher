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

## Build and licence

`ci/build-ltw.sh [all|arm|arm64|x86|x86_64]` clones the pinned commit, builds
`libltw.so` with the NDK for those ABIs, and copies it into
`ZalithLauncher/src/main/jniLibs/<abi>/`. CI runs it before the APK step, so the
library in a build always comes from the pinned commit. Nothing of LTW's source
lives in this repository. LGPL-3.0 obligations are attribution and notices, both
in `NOTICE.md`; the library keeps its own embedded notice string.
