/*
 * paths.h - supplied by us, not part of MojoLauncher/mojoexec.
 *
 * mojoexec.c, vulkan_loader.c and driver_helper/nsbypass.c all `#include
 * "paths.h"`, but that header exists nowhere in the published mojoexec tree at
 * commit 52e770a66 (checked the whole history, and MojoLauncher/MojoLauncher
 * and MojoLauncher/glfw). It presumably comes from the consuming app project.
 *
 * Nothing in the sources we build actually needs it: driver_helper/nsbypass.c
 * defines its own SEARCH_PATH and LINKER_SEARCH_PATH, and mojoexec.c uses only
 * its own locals. This file exists so their unmodified sources compile; keep it
 * empty until a build proves a real dependency.
 */
#ifndef MOJOEXEC_PATHS_SHIM_H
#define MOJOEXEC_PATHS_SHIM_H
#endif
