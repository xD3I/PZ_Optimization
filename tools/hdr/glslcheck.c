// Compiles and links GLSL fragment units with the real driver (headless EGL, desktop GL compatibility context),
// printing the info logs: checks pzopt's shader injections against the game's shaders without launching the game.
//   cc -O2 -o /tmp/glslcheck tools/hdr/glslcheck.c -lEGL -lGL && /tmp/glslcheck vert.glsl frag1.glsl [frag2.glsl...]
//   /tmp/glslcheck unit.comp: a compute unit alone (a first argument ending in .comp; pzopt.GroundTracks, 2026-10-24)
//   a later argument ending in .geom is a geometry unit (pzopt.TorchShadowMap's cells, 2026-10-26)
//   GLSLCHECK_EVAL=colours.txt (lines "r g b"): after the link, each colour goes through the program as a 1x1 DIFFUSE texture
//   into a float target, every other uniform 0; prints "eval r g b" a line (tests/pzopt/HueKeepTest, 2026-12-24)
#include <string.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#define GL_GLEXT_PROTOTYPES
#include <GL/gl.h>
#include <GL/glext.h>
#include <stdio.h>
#include <stdlib.h>

static char *slurp(const char *p) {
   FILE *f = fopen(p, "rb");
   if (!f) { perror(p); exit(2); }
   fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
   char *b = malloc(n + 1); fread(b, 1, n, f); b[n] = 0; fclose(f);
   return b;
}

static GLuint unit(GLenum type, const char *path) {
   const char *src = slurp(path);
   GLuint s = glCreateShader(type);
   glShaderSource(s, 1, &src, NULL);
   glCompileShader(s);
   GLint ok; char log[8192];
   glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
   glGetShaderInfoLog(s, sizeof log, NULL, log);
   printf("%s: compile %s\n%s", path, ok ? "ok" : "FAILED", log);
   return s;
}

static void eval(GLuint p, const char *path) {
   FILE *f = fopen(path, "r");
   if (!f) { perror(path); exit(2); }
   GLuint tex[2], fbo, vao, vb;
   glGenTextures(2, tex);
   for (int i = 0; i < 2; i++) {
      glBindTexture(GL_TEXTURE_2D, tex[i]);
      glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
      glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
      glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 1, 1, 0, GL_RGBA, GL_FLOAT, NULL);
   }
   glGenFramebuffers(1, &fbo);
   glBindFramebuffer(GL_FRAMEBUFFER, fbo);
   glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[1], 0);
   glViewport(0, 0, 1, 1);
   glBindTexture(GL_TEXTURE_2D, tex[0]);
   static const float tri[] = {-1, -1, 0, 0, 3, -1, 2, 0, -1, 3, 0, 2}, one[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
   glGenVertexArrays(1, &vao); glBindVertexArray(vao);
   glGenBuffers(1, &vb); glBindBuffer(GL_ARRAY_BUFFER, vb);
   glBufferData(GL_ARRAY_BUFFER, sizeof tri, tri, GL_STATIC_DRAW);
   glVertexAttribPointer(0, 2, GL_FLOAT, 0, 16, (void *)0); glEnableVertexAttribArray(0);
   glVertexAttribPointer(1, 2, GL_FLOAT, 0, 16, (void *)8); glEnableVertexAttribArray(1);
   glUseProgram(p);
   glUniformMatrix4fv(glGetUniformLocation(p, "ModelViewProjection"), 1, 0, one);
   glUniform1f(glGetUniformLocation(p, "bgl_RenderedTextureWidth"), 1);
   glUniform1f(glGetUniformLocation(p, "bgl_RenderedTextureHeight"), 1);
   glUniform2f(glGetUniformLocation(p, "TextureSize"), 1, 1);
   float c[4] = {0, 0, 0, 1}, o[4];
   while (fscanf(f, "%f %f %f", c, c + 1, c + 2) == 3) {
      glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RGBA, GL_FLOAT, c);
      glDrawArrays(GL_TRIANGLES, 0, 3);
      glReadPixels(0, 0, 1, 1, GL_RGBA, GL_FLOAT, o);
      printf("eval %.6f %.6f %.6f\n", o[0], o[1], o[2]);
   }
   fclose(f);
}

int main(int argc, char **argv) {
   EGLDisplay d = eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL);
   if (d == EGL_NO_DISPLAY) d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
   eglInitialize(d, NULL, NULL);
   eglBindAPI(EGL_OPENGL_API);
   EGLint ca[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
   EGLConfig cfg; EGLint n;
   eglChooseConfig(d, ca, &cfg, 1, &n);
   EGLint cx[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 3,
                  EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_COMPATIBILITY_PROFILE_BIT, EGL_NONE};
   EGLContext c = eglCreateContext(d, cfg, EGL_NO_CONTEXT, cx);
   EGLint pa[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
   EGLSurface s = eglCreatePbufferSurface(d, cfg, pa);
   if (!eglMakeCurrent(d, s, s, c)) { fprintf(stderr, "no context\n"); return 1; }
   printf("GL %s\n", glGetString(GL_RENDERER));
   GLuint p = glCreateProgram();
   size_t l1 = strlen(argv[1]);
   if (l1 > 5 && strcmp(argv[1] + l1 - 5, ".comp") == 0) {
      glAttachShader(p, unit(GL_COMPUTE_SHADER, argv[1]));
   } else {
      glAttachShader(p, unit(GL_VERTEX_SHADER, argv[1]));
      for (int i = 2; i < argc; i++) {
         size_t l = strlen(argv[i]);
         glAttachShader(p, unit(l > 5 && strcmp(argv[i] + l - 5, ".geom") == 0 ? GL_GEOMETRY_SHADER : GL_FRAGMENT_SHADER, argv[i]));
      }
   }
   glLinkProgram(p);
   GLint ok; char log[8192];
   glGetProgramiv(p, GL_LINK_STATUS, &ok);
   glGetProgramInfoLog(p, sizeof log, NULL, log);
   printf("link %s\n%s", ok ? "ok" : "FAILED", log);
   if (!ok) return 1;
   // the game's ShaderProgram.compile also validates, with every sampler still on unit 0: two sampler types on one unit
   // fail there on Mesa (pzopt.PixelLight, 2026-09-25)
   // GLSLCHECK_UNITS=1: validate as at draw time instead, each active sampler on its own unit. For programs pzopt links
   // itself (FogPass.link: no validate at link, every sampler given a unit before the draw), 2026-11-17
   if (getenv("GLSLCHECK_UNITS")) {
      glUseProgram(p);
      GLint count; glGetProgramiv(p, GL_ACTIVE_UNIFORMS, &count);
      int next = 1;
      for (GLint i = 0; i < count; i++) {
         char name[256]; GLint size; GLenum type;
         glGetActiveUniform(p, i, sizeof name, NULL, &size, &type, name);
         switch (type) {
            case GL_SAMPLER_1D: case GL_SAMPLER_2D: case GL_SAMPLER_3D: case GL_SAMPLER_CUBE: case GL_SAMPLER_2D_SHADOW:
            case GL_SAMPLER_2D_ARRAY: case GL_SAMPLER_BUFFER: case GL_SAMPLER_2D_RECT: case GL_SAMPLER_2D_MULTISAMPLE:
            case GL_INT_SAMPLER_2D: case GL_INT_SAMPLER_3D: case GL_INT_SAMPLER_BUFFER:
            case GL_UNSIGNED_INT_SAMPLER_2D: case GL_UNSIGNED_INT_SAMPLER_3D: case GL_UNSIGNED_INT_SAMPLER_BUFFER:
               glUniform1i(glGetUniformLocation(p, name), next++);
               break;
         }
      }
   }
   glValidateProgram(p);
   glGetProgramiv(p, GL_VALIDATE_STATUS, &ok);
   glGetProgramInfoLog(p, sizeof log, NULL, log);
   printf("validate %s\n%s", ok ? "ok" : "FAILED", log);
   if (getenv("GLSLCHECK_EVAL")) eval(p, getenv("GLSLCHECK_EVAL"));
   return ok ? 0 : 1;
}
