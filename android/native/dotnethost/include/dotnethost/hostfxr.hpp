#ifndef DOTNETHOST_HOSTFXR_HPP
#define DOTNETHOST_HOSTFXR_HPP

/**
 * Wrapper around the hostfxr library.
 * Uses initialize_for_dotnet_command_line and run_app.
 */

#include <string>
#include <memory>
#include "bindings.hpp"
#include "pdcstring.hpp"
#include "error.hpp"

namespace dotnethost {

class HostfxrContextForCommandLine;

class Hostfxr : public std::enable_shared_from_this<Hostfxr> {
public:
    ~Hostfxr();

    /**
     * Load the hostfxr shared library from the given path.
     * @param path Path to the hostfxr library.
     * @return A shared Hostfxr instance.
     * @throws HostingException If the path is invalid or loading fails.
     */
    static std::shared_ptr<Hostfxr> load_from_path(const PdCString& path);

    /**
     * Initialize .NET with command-line arguments and a runtime root.
     * @param assembly_path Path to the assembly to run.
     * @param argc Number of additional arguments.
     * @param argv Additional command-line arguments.
     * @param dotnet_root Root directory of the .NET runtime.
     * @return A command-line context.
     * @throws HostingException If initialization fails.
     */
    std::unique_ptr<HostfxrContextForCommandLine> initialize_for_command_line(
        const PdCString& assembly_path,
        int argc,
        const char* const* argv,
        const PdCString& dotnet_root
    );

    // Internal access
    bindings::hostfxr_run_app_fn get_run_app_fn() const { return run_app_fn_; }
    bindings::hostfxr_close_fn get_close_fn() const { return close_fn_; }

    /**
     * Register a thread-local error writer.
     * @param writer Callback to install, or nullptr to unregister.
     * @return The previously registered callback.
     */
    bindings::hostfxr_error_writer_fn set_error_writer(bindings::hostfxr_error_writer_fn writer);

private:
    Hostfxr(void* library_handle, const PdCString& hostfxr_path);

    void* library_handle_;
    PdCString hostfxr_path_;

    // Host entry points
    bindings::hostfxr_initialize_for_dotnet_command_line_fn initialize_for_dotnet_command_line_fn_;
    bindings::hostfxr_run_app_fn run_app_fn_;
    bindings::hostfxr_close_fn close_fn_;
    bindings::hostfxr_set_error_writer_fn set_error_writer_fn_;

    void load_functions();
    static bool validate_library_path(const std::string& path);
};

} // namespace dotnethost

#endif // DOTNETHOST_HOSTFXR_HPP
