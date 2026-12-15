#include <SDL3/SDL_stdinc.h>
#include "dotnet/dotnet_launcher.hpp"

#include <cstdlib>
#include <unistd.h>
#include <mutex>
#include <utility>
#include <dlfcn.h>
#include <filesystem>
#include <map>
#include <stdexcept>

#include <jni.h>

#include "dotnethost/bindings.hpp"
#include "dotnethost/context.hpp"
#include "dotnethost/error.hpp"
#include "dotnethost/hostfxr.hpp"
#include "dotnethost/nethost.hpp"
#include "dotnethost/pdcstring.hpp"
#include "logger.hpp"

namespace {

std::mutex g_error_mutex;
std::string g_last_error;

void set_error(std::string message) {
    std::lock_guard lock(g_error_mutex);
    g_last_error = std::move(message);
}

void hostfxr_error_writer(const char* message) {
    if (message != nullptr) {
        mobile_launcher::log_error(message);
        set_error(message);
    }
}

std::string append_hostfxr_error(std::string message) {
    const auto current = mobile_launcher::dotnet::last_error();
    if (!current.empty()) {
        message += "\n[hostfxr]\n";
        message += current;
    }
    return message;
}

// Microsoft Android runtime packs expose CoreCLR directly and omit hostfxr.
int launch_coreclr(const std::string& assembly, const std::vector<std::string>& args,
                 const std::filesystem::path& framework) {
    namespace fs = std::filesystem;
    const auto app = fs::path(assembly).parent_path();
    void* library = dlopen((framework / "libcoreclr.so").c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) throw std::runtime_error(dlerror());
    using Initialize = int (*)(const char*, const char*, int, const char**, const char**, void**, unsigned*);
    using Execute = int (*)(void*, unsigned, int, const char**, const char*, unsigned*);
    const auto initialize = reinterpret_cast<Initialize>(dlsym(library, "coreclr_initialize"));
    const auto execute = reinterpret_cast<Execute>(dlsym(library, "coreclr_execute_assembly"));
    if (!initialize || !execute) throw std::runtime_error("Missing CoreCLR hosting exports");

    std::map<std::string, fs::path> assemblies;
    for (const auto& directory : {app, framework}) {
        for (const auto& entry : fs::directory_iterator(directory)) {
            if (entry.path().extension() == ".dll" && entry.is_regular_file())
                assemblies.try_emplace(entry.path().filename().string(), entry.path());
        }
    }
    std::string trusted;
    for (const auto& [name, path] : assemblies) {
        if (!trusted.empty()) trusted += ':';
        trusted += path.string();
    }
    const std::string base = app.string() + "/";
    const char* keys[] = {"TRUSTED_PLATFORM_ASSEMBLIES", "APP_PATHS", "APP_CONTEXT_BASE_DIRECTORY",
                          "NATIVE_DLL_SEARCH_DIRECTORIES", "System.Globalization.Invariant"};
    const char* invariant = std::getenv("DOTNET_SYSTEM_GLOBALIZATION_INVARIANT");
    const char* values[] = {trusted.c_str(), app.c_str(), base.c_str(), framework.c_str(),
                            invariant && std::string_view(invariant) == "1" ? "true" : "false"};
    void* host = nullptr;
    unsigned domain = 0;
    int result = initialize(assembly.c_str(), assembly.c_str(), 5, keys, values, &host, &domain);
    if (result < 0) {
        set_error("coreclr_initialize failed: " + std::to_string(result));
        return static_cast<int>(dotnethost::bindings::StatusCode::CoreClrInitFailure);
    }
    std::vector<const char*> argv;
    for (const auto& arg : args) argv.push_back(arg.c_str());
    unsigned exit_code = 0;
    result = execute(host, domain, static_cast<int>(argv.size()), argv.data(), assembly.c_str(), &exit_code);
    if (result < 0) throw std::runtime_error("coreclr_execute_assembly failed: " + std::to_string(result));
    return static_cast<int>(exit_code);
}

}

namespace mobile_launcher::dotnet {

int launch(const std::string& assembly_path,
           const std::vector<std::string>& args,
           const std::string& dotnet_root) {
    set_error("");

    if (assembly_path.empty()) {
        set_error("assembly path is empty");
        return -1;
    }
    if (dotnet_root.empty()) {
        set_error("DOTNET_ROOT is empty");
        return -1;
    }

    if (setenv("DOTNET_ROOT", dotnet_root.c_str(), 1) != 0) {
        set_error("failed to set DOTNET_ROOT");
        return -1;
    }

    try {
        const auto shared = std::filesystem::path(dotnet_root) / "shared/Microsoft.NETCore.App";
        if (std::filesystem::is_directory(shared / "11.0.0"))
            return launch_coreclr(assembly_path, args, shared / "11.0.0");
#ifdef TML_NET10_VERSION
        if (std::filesystem::is_directory(shared / TML_NET10_VERSION))
            return launch_coreclr(assembly_path, args, shared / TML_NET10_VERSION);
#endif
#if defined(__arm__)
        throw std::runtime_error("Android ARM requires the .NET 11 runtime pack");
#else
        auto hostfxr = dotnethost::Nethost::load_hostfxr();
        if (!hostfxr) {
            set_error("hostfxr loading returned null");
            return -1;
        }

        hostfxr->set_error_writer(hostfxr_error_writer);

        std::vector<const char*> raw_args;
        raw_args.reserve(args.size());
        for (const auto& arg : args) {
            raw_args.push_back(arg.c_str());
        }

        auto context = hostfxr->initialize_for_command_line(
            dotnethost::PdCString::from_str(assembly_path),
            static_cast<int>(raw_args.size()),
            raw_args.data(),
            dotnethost::PdCString::from_str(dotnet_root)
        );
        if (!context) {
            set_error(append_hostfxr_error("hostfxr initialization returned null"));
            return -1;
        }

        const auto result = context->run_app();
        const int exit_code = result.value();
        if (exit_code != 0) {
            set_error(append_hostfxr_error("managed application exited with code " + std::to_string(exit_code)));
        }
        return exit_code;
#endif
    } catch (const dotnethost::HostingException& error) {
        set_error(append_hostfxr_error(std::string("hostfxr error: ") + error.what()));
        return -1;
    } catch (const std::exception& error) {
        set_error(std::string("native host error: ") + error.what());
        return -2;
    }
}

std::string last_error() {
    std::lock_guard lock(g_error_mutex);
    return g_last_error;
}

}

extern "C" JNIEXPORT jint JNICALL
Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeChdir(JNIEnv* env, jclass, jstring path) {
    if (path == nullptr) return -1;
    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (chars == nullptr) return -1;
    const int result = chdir(chars);
    env->ReleaseStringUTFChars(path, chars);
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeSetEnv(
    JNIEnv* env,
    jclass,
    jstring name,
    jstring value
) {
    if (name == nullptr || value == nullptr) return -1;
    const char* name_chars = env->GetStringUTFChars(name, nullptr);
    const char* value_chars = env->GetStringUTFChars(value, nullptr);
    if (name_chars == nullptr || value_chars == nullptr) {
        if (name_chars != nullptr) env->ReleaseStringUTFChars(name, name_chars);
        if (value_chars != nullptr) env->ReleaseStringUTFChars(value, value_chars);
        return -1;
    }
    // SDL3 snapshots the environment before the launcher selects a renderer.
    const int result = SDL_setenv_unsafe(name_chars, value_chars, 1);
    env->ReleaseStringUTFChars(name, name_chars);
    env->ReleaseStringUTFChars(value, value_chars);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(mobile_launcher::dotnet::last_error().c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeLaunch(
    JNIEnv* env,
    jclass,
    jstring assembly_path,
    jobjectArray args,
    jstring dotnet_root
) {
    if (assembly_path == nullptr || args == nullptr || dotnet_root == nullptr) {
        set_error("JNI launch received a null argument");
        return -1;
    }

    const char* assembly_chars = env->GetStringUTFChars(assembly_path, nullptr);
    const char* root_chars = env->GetStringUTFChars(dotnet_root, nullptr);
    if (assembly_chars == nullptr || root_chars == nullptr) {
        if (assembly_chars != nullptr) env->ReleaseStringUTFChars(assembly_path, assembly_chars);
        if (root_chars != nullptr) env->ReleaseStringUTFChars(dotnet_root, root_chars);
        set_error("JNI failed to read launch strings");
        return -1;
    }

    std::string assembly(assembly_chars);
    std::string root(root_chars);
    env->ReleaseStringUTFChars(assembly_path, assembly_chars);
    env->ReleaseStringUTFChars(dotnet_root, root_chars);

    std::vector<std::string> native_args;
    const jsize length = env->GetArrayLength(args);
    native_args.reserve(static_cast<size_t>(length));
    for (jsize index = 0; index < length; ++index) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(args, index));
        if (item == nullptr) continue;
        const char* chars = env->GetStringUTFChars(item, nullptr);
        if (chars != nullptr) {
            native_args.emplace_back(chars);
            env->ReleaseStringUTFChars(item, chars);
        }
        env->DeleteLocalRef(item);
    }

    return mobile_launcher::dotnet::launch(assembly, native_args, root);
}
