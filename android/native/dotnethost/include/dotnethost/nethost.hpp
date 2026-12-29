#ifndef DOTNETHOST_NETHOST_HPP
#define DOTNETHOST_NETHOST_HPP

/**
 * Discover and load hostfxr through nethost.
 * Only load_hostfxr() is exposed.
 */

#include <memory>
#include "bindings.hpp"
#include "pdcstring.hpp"
#include "error.hpp"

namespace dotnethost {

class Hostfxr;

class Nethost {
public:
    /**
     * Find and load the hostfxr library.
     * Resolve the location using DOTNET_ROOT.
     * @return The loaded Hostfxr instance.
     * @throws HostingException If loading fails.
     */
    static std::shared_ptr<Hostfxr> load_hostfxr();

private:
    Nethost() = delete;

    static PdCString get_hostfxr_path();
    static PdCString get_hostfxr_path_internal(const bindings::get_hostfxr_parameters* parameters);
    static bindings::get_hostfxr_path_fn load_nethost_function();
};

} // namespace dotnethost

#endif // DOTNETHOST_NETHOST_HPP
