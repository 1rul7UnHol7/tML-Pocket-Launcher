#ifndef DOTNETHOST_CONTEXT_HPP
#define DOTNETHOST_CONTEXT_HPP

/**
 * Hostfxr execution context.
 * Only command-line startup is supported.
 */

#include <memory>
#include "bindings.hpp"
#include "error.hpp"

namespace dotnethost {

class Hostfxr;

/**
 * Command-line execution context.
 * Created by Hostfxr::initialize_for_command_line().
 */
class HostfxrContextForCommandLine {
public:
    HostfxrContextForCommandLine(
        bindings::hostfxr_handle handle,
        std::shared_ptr<Hostfxr> hostfxr
    );
    ~HostfxrContextForCommandLine();

    // Move-only handle.
    HostfxrContextForCommandLine(const HostfxrContextForCommandLine&) = delete;
    HostfxrContextForCommandLine& operator=(const HostfxrContextForCommandLine&) = delete;
    HostfxrContextForCommandLine(HostfxrContextForCommandLine&& other) noexcept;
    HostfxrContextForCommandLine& operator=(HostfxrContextForCommandLine&& other) noexcept;

    /**
     * Run the application and wait for it to exit.
     * @return The application exit code or a managed error code.
     */
    AppOrHostingResult run_app();

    /**
     * Close explicitly or let the destructor close the context.
     */
    void close();

    bindings::hostfxr_handle handle() const { return handle_; }

private:
    bindings::hostfxr_handle handle_;
    std::shared_ptr<Hostfxr> hostfxr_;
    bool closed_;
};

} // namespace dotnethost

#endif // DOTNETHOST_CONTEXT_HPP
