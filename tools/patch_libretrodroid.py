"""
Adds live PS1 RAM read/write to LibretroDroid so Junction's Editor can change
names, levels, items and so on while a game runs. Run from the repo root after
cloning LibretroDroid into external/LibretroDroid.
"""
import sys
from pathlib import Path

root = Path("external/LibretroDroid/libretrodroid/src/main")


def patch(path: Path, anchor: str, insert: str, after: bool = True) -> None:
    text = path.read_text()
    if insert.strip() in text:
        return
    if anchor not in text:
        sys.exit(f"patch_libretrodroid: anchor not found in {path}: {anchor!r}")
    text = text.replace(anchor, anchor + insert if after else insert + anchor, 1)
    path.write_text(text)


# C++ class declaration
patch(root / "cpp/libretrodroid.h",
      "    bool unserializeSRAM(int8_t *data, size_t size);\n",
      "    std::vector<int8_t> readMemory(size_t offset, size_t length);\n"
      "    bool writeMemory(size_t offset, int8_t *data, size_t length);\n")

# C++ implementation
patch(root / "cpp/libretrodroid.cpp",
      "void LibretroDroid::onSurfaceChanged(",
      """std::vector<int8_t> LibretroDroid::readMemory(size_t offset, size_t length) {
    size_t size = core->retro_get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
    auto* source = static_cast<int8_t*>(core->retro_get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
    if (source == nullptr || offset >= size) return {};
    if (offset + length > size) length = size - offset;
    return {source + offset, source + offset + length};
}

bool LibretroDroid::writeMemory(size_t offset, int8_t *data, size_t length) {
    size_t size = core->retro_get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
    auto* target = static_cast<int8_t*>(core->retro_get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
    if (target == nullptr || offset + length > size) return false;
    memcpy(target + offset, data, length);
    return true;
}

""", after=False)

# JNI bridge
patch(root / "cpp/libretrodroidjni.cpp",
      "JNIEXPORT void JNICALL Java_com_swordfish_libretrodroid_LibretroDroid_reset(",
      """JNIEXPORT jbyteArray JNICALL Java_com_swordfish_libretrodroid_LibretroDroid_readMemory(
    JNIEnv* env,
    jclass obj,
    jint offset,
    jint length
) {
    auto data = LibretroDroid::getInstance().readMemory((size_t) offset, (size_t) length);
    auto size = static_cast<jsize>(data.size());
    jbyteArray result = env->NewByteArray(size);
    env->SetByteArrayRegion(result, 0, size, data.data());
    return result;
}

JNIEXPORT jboolean JNICALL Java_com_swordfish_libretrodroid_LibretroDroid_writeMemory(
    JNIEnv* env,
    jclass obj,
    jint offset,
    jbyteArray bytes
) {
    jboolean isCopy = JNI_FALSE;
    jbyte* data = env->GetByteArrayElements(bytes, &isCopy);
    jsize size = env->GetArrayLength(bytes);
    bool ok = LibretroDroid::getInstance().writeMemory((size_t) offset, data, (size_t) size);
    env->ReleaseByteArrayElements(bytes, data, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

""", after=False)

# Java natives
patch(root / "java/com/swordfish/libretrodroid/LibretroDroid.java",
      "    public static native boolean unserializeSRAM(byte[] sram);\n",
      "    public static native byte[] readMemory(int offset, int length);\n"
      "    public static native boolean writeMemory(int offset, byte[] data);\n")

# Kotlin session API (runs on the emulator thread, safe while paused)
patch(root / "java/com/swordfish/libretrodroid/session/LibretroDroidSession.kt",
      "    suspend fun setCheat(index: Int, enabled: Boolean, code: String) {\n",
      """    suspend fun readMemory(offset: Int, length: Int): ByteArray {
        return execute { LibretroDroid.readMemory(offset, length) }
    }

    suspend fun writeMemory(offset: Int, data: ByteArray): Boolean {
        return execute { LibretroDroid.writeMemory(offset, data) }
    }

""", after=False)

# Phones only have OpenGL ES. Refuse desktop OpenGL so cores (SwanStation) fall back to GLES
# instead of compiling desktop shaders that the driver rejects.
patch(root / "cpp/environment.cpp",
      "    useHWAcceleration = true;\n    useDepth = hw_render_callback->depth;\n",
      """    if (hw_render_callback->context_type == RETRO_HW_CONTEXT_OPENGL ||
        hw_render_callback->context_type == RETRO_HW_CONTEXT_OPENGL_CORE) {
        return false;
    }
""", after=False)

# Cores may pass the disk control struct from their stack (SwanStation does); copy it instead of
# keeping a pointer that goes stale, which crashed any later disc query.
patch(root / "cpp/environment.cpp",
      "            retro_disk_control_callback = static_cast<struct retro_disk_control_callback*>(data);\n",
      """            static struct retro_disk_control_callback disk_control_copy;
            disk_control_copy = *static_cast<struct retro_disk_control_callback*>(data);
            retro_disk_control_callback = &disk_control_copy;
""", after=False)
text = (root / "cpp/environment.cpp").read_text()
text = text.replace("            retro_disk_control_callback = static_cast<struct retro_disk_control_callback*>(data);\n", "", 1)
(root / "cpp/environment.cpp").write_text(text)

# Hardware cores (SwanStation) leave their GL state bound when they hand over a frame. LibretroDroid
# draws with client-side vertex arrays, which silently draw nothing while a core's VAO is bound,
# so the screen stays black. Reset the state for our draw and restore the core's afterwards.
patch(root / "cpp/libretrodroid.cpp",
      "#include <jni.h>\n",
      "#include <GLES3/gl3.h>\n")
patch(root / "cpp/libretrodroid.cpp",
      "        video->onNewFrame(data, width, height, pitch);\n        video->renderFrame();\n",
      """        GLint jdVao = 0, jdArray = 0, jdElement = 0, jdUnpack = 0, jdSampler0 = 0, jdSampler1 = 0, jdActive = 0;
        GLboolean jdScissor = glIsEnabled(GL_SCISSOR_TEST), jdBlend = glIsEnabled(GL_BLEND),
                  jdCull = glIsEnabled(GL_CULL_FACE), jdStencil = glIsEnabled(GL_STENCIL_TEST),
                  jdDepth = glIsEnabled(GL_DEPTH_TEST);
        GLboolean jdMask[4];
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &jdVao);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &jdArray);
        glGetIntegerv(GL_ELEMENT_ARRAY_BUFFER_BINDING, &jdElement);
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &jdUnpack);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &jdActive);
        glActiveTexture(GL_TEXTURE0); glGetIntegerv(GL_SAMPLER_BINDING, &jdSampler0);
        glActiveTexture(GL_TEXTURE1); glGetIntegerv(GL_SAMPLER_BINDING, &jdSampler1);
        glGetBooleanv(GL_COLOR_WRITEMASK, jdMask);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glBindSampler(0, 0); glBindSampler(1, 0);
        glDisable(GL_SCISSOR_TEST); glDisable(GL_BLEND); glDisable(GL_CULL_FACE); glDisable(GL_STENCIL_TEST);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
""", after=False)
patch(root / "cpp/libretrodroid.cpp",
      "        video->onNewFrame(data, width, height, pitch);\n        video->renderFrame();\n",
      """        glBindVertexArray(jdVao);
        glBindBuffer(GL_ARRAY_BUFFER, jdArray);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, jdElement);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, jdUnpack);
        glActiveTexture(GL_TEXTURE0); glBindSampler(0, jdSampler0);
        glActiveTexture(GL_TEXTURE1); glBindSampler(1, jdSampler1);
        glActiveTexture(jdActive);
        if (jdScissor) glEnable(GL_SCISSOR_TEST);
        if (jdBlend) glEnable(GL_BLEND);
        if (jdCull) glEnable(GL_CULL_FACE);
        if (jdStencil) glEnable(GL_STENCIL_TEST);
        if (jdDepth) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
        glColorMask(jdMask[0], jdMask[1], jdMask[2], jdMask[3]);
""", after=True)

# Hardware frames: LibretroDroid showed its whole framebuffer texture even when the core drew a
# different-sized frame into it, cropping or shrinking the picture (SwanStation at 2x-5x).
# Keep the framebuffer at least as big as any frame, and sample only the part the frame covers.
patch(root / "cpp/renderers/renderer.h",
      "    virtual PassData getPassData(unsigned int layer) = 0;\n",
      "    virtual std::pair<float, float> getTextureScale() { return {1.0F, 1.0F}; }\n")
patch(root / "cpp/renderers/es3/framebufferrenderer.h",
      "    void updateRenderedResolution(unsigned int width, unsigned int height) override;\n",
      "    std::pair<float, float> getTextureScale() override;\n")
patch(root / "cpp/renderers/es3/framebufferrenderer.cpp",
      "    Renderer::onNewFrame(data, width, height, pitch);\n",
      """    // Match the framebuffer to the frames the core draws, so filters read the right pixel size.
    if (width > 0 && height > 0 && (width != this->width || height != this->height)) {
        this->width = width;
        this->height = height;
        isDirty = true;
    }
""")
patch(root / "cpp/renderers/es3/framebufferrenderer.cpp",
      "void FramebufferRenderer::setShaders(ShaderManager::Chain shaders) {\n",
      """std::pair<float, float> FramebufferRenderer::getTextureScale() {
    if (width == 0 || height == 0 || lastFrameSize.first <= 0 || lastFrameSize.second <= 0) return {1.0F, 1.0F};
    return {
        std::min(1.0F, (float) lastFrameSize.first / (float) width),
        std::min(1.0F, (float) lastFrameSize.second / (float) height)
    };
}

""", after=False)
fb = root / "cpp/renderers/es3/framebufferrenderer.cpp"
t = fb.read_text()
old = """    if (this->width != width || this->height != height) {
        this->width = width;
        this->height = height;
        isDirty = true;
    }"""
new = """    // Only grow: the core may announce a smaller size than the frames it draws.
    if (width > this->width || height > this->height) {
        this->width = std::max(this->width, width);
        this->height = std::max(this->height, height);
        isDirty = true;
    }"""
if old in t:
    t = t.replace(old, new, 1)
if "#include <algorithm>" not in t:
    t = t.replace("#include <stdexcept>\n", "#include <stdexcept>\n#include <algorithm>\n", 1)
fb.write_text(t)
patch(root / "cpp/video.cpp",
      "        auto coordinates = videoLayout.getTextureCoordinates();\n",
      """        auto coordinates = videoLayout.getTextureCoordinates();
        if (i == 0) {
            auto scale = renderer->getTextureScale();
            for (size_t c = 0; c + 1 < coordinates.size(); c += 2) {
                coordinates[c] *= scale.first;
                coordinates[c + 1] *= scale.second;
            }
        }
""", after=False)
v = (root / "cpp/video.cpp").read_text()
dup = "        auto coordinates = videoLayout.getTextureCoordinates();\n        if (i == 0) {"
# the anchor line was inserted before the original one: drop the original duplicate declaration
v = v.replace("        }\n        auto coordinates = videoLayout.getTextureCoordinates();\n        glVertexAttribPointer(shader.gvCoordinateHandle",
              "        }\n        glVertexAttribPointer(shader.gvCoordinateHandle", 1)
(root / "cpp/video.cpp").write_text(v)

print("patch_libretrodroid: done")
