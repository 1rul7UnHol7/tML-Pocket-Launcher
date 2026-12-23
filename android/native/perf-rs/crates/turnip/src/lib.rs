use std::ffi::{c_void, CStr, CString};
#[cfg(unix)]
use std::fs;
use std::mem::size_of;
use std::os::raw::{c_char, c_int};
#[cfg(unix)]
use std::os::unix::fs::MetadataExt;
use std::ptr;
use std::sync::atomic::{AtomicPtr, Ordering};
use std::sync::Mutex;

const TAG: &[u8] = b"tMLPocketTurnip\0";
const ANDROID_LOG_INFO: c_int = 4;
const ANDROID_LOG_WARN: c_int = 5;

const RTLD_NOW: c_int = 2;
const RTLD_LOCAL: c_int = 0;
const ADRENOTOOLS_DRIVER_CUSTOM: c_int = 1 << 0;
const SDL_HINT_VULKAN_LIBRARY: &[u8] = b"SDL_VULKAN_LIBRARY\0";
const SDL_HINT_OVERRIDE: c_int = 2;
const O_RDWR: c_int = 2;

const VK_SUCCESS: i32 = 0;
const VK_ERROR_INITIALIZATION_FAILED: i32 = -3;
const VK_STRUCTURE_TYPE_APPLICATION_INFO: i32 = 0;
const VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO: i32 = 1;
const VK_API_VERSION_1_0: u32 = 1 << 22;
const VK_API_VERSION_1_1: u32 = (1 << 22) | (1 << 12);
const QUALCOMM_VENDOR_ID: u32 = 0x5143;

type VkResult = i32;
type VkInstance = *mut c_void;
type VkPhysicalDevice = *mut c_void;
type PfnVkVoidFunction = Option<unsafe extern "C" fn()>;

type PfnVkGetInstanceProcAddr =
    unsafe extern "C" fn(VkInstance, *const c_char) -> PfnVkVoidFunction;
type PfnVkEnumerateInstanceVersion = unsafe extern "C" fn(*mut u32) -> VkResult;
type PfnVkCreateInstance =
    unsafe extern "C" fn(*const VkInstanceCreateInfo, *const c_void, *mut VkInstance) -> VkResult;
type PfnVkDestroyInstance = unsafe extern "C" fn(VkInstance, *const c_void);
type PfnVkEnumeratePhysicalDevices =
    unsafe extern "C" fn(VkInstance, *mut u32, *mut VkPhysicalDevice) -> VkResult;
type PfnVkGetPhysicalDeviceProperties =
    unsafe extern "C" fn(VkPhysicalDevice, *mut VkPhysicalDeviceProperties);

#[repr(C)]
#[derive(Clone, Copy)]
struct VkApplicationInfo {
    s_type: i32,
    p_next: *const c_void,
    p_application_name: *const c_char,
    application_version: u32,
    p_engine_name: *const c_char,
    engine_version: u32,
    api_version: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct VkInstanceCreateInfo {
    s_type: i32,
    p_next: *const c_void,
    flags: u32,
    p_application_info: *const VkApplicationInfo,
    enabled_layer_count: u32,
    pp_enabled_layer_names: *const *const c_char,
    enabled_extension_count: u32,
    pp_enabled_extension_names: *const *const c_char,
}

#[repr(C, align(8))]
struct VkPhysicalDeviceProperties {
    api_version: u32,
    driver_version: u32,
    vendor_id: u32,
    device_id: u32,
    device_type: u32,
    device_name: [c_char; 256],
    _rest: [u8; 824 - 276],
}

#[repr(C)]
struct DlPhdrInfo {
    dlpi_addr: usize,
    dlpi_name: *const c_char,
    dlpi_phdr: *const c_void,
    dlpi_phnum: u16,
    _rest: [u8; 64 - 26],
}

#[cfg(target_pointer_width = "64")]
const _: () = {
    assert!(size_of::<VkApplicationInfo>() == 48);
    assert!(size_of::<VkInstanceCreateInfo>() == 64);
    assert!(size_of::<VkPhysicalDeviceProperties>() == 824);
    assert!(std::mem::align_of::<VkPhysicalDeviceProperties>() == 8);
    assert!(std::mem::offset_of!(VkPhysicalDeviceProperties, vendor_id) == 8);
    assert!(std::mem::offset_of!(VkPhysicalDeviceProperties, device_name) == 20);
    assert!(size_of::<DlPhdrInfo>() == 64);
    assert!(std::mem::offset_of!(DlPhdrInfo, dlpi_name) == 8);
};

#[cfg(target_os = "android")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    fn dlsym(handle: *mut c_void, symbol: *const c_char) -> *mut c_void;
    fn dlclose(handle: *mut c_void) -> c_int;
    fn dl_iterate_phdr(
        callback: unsafe extern "C" fn(*mut DlPhdrInfo, usize, *mut c_void) -> c_int,
        data: *mut c_void,
    ) -> c_int;
    fn open(path: *const c_char, oflag: c_int, ...) -> c_int;
    fn close(fd: c_int) -> c_int;
    fn adrenotools_open_libvulkan(
        dlopen_mode: c_int,
        feature_flags: c_int,
        tmp_lib_dir: *const c_char,
        hook_lib_dir: *const c_char,
        custom_driver_dir: *const c_char,
        custom_driver_name: *const c_char,
        file_redirect_dir: *const c_char,
        user_mapping_handle: *mut *mut c_void,
    ) -> *mut c_void;
    fn adrenotools_set_turbo(turbo: bool);
    fn SDL_SetHintWithPriority(
        name: *const c_char,
        value: *const c_char,
        priority: c_int,
    ) -> bool;
    fn SDL_ResetHint(name: *const c_char) -> bool;
}

#[cfg(not(target_os = "android"))]
#[allow(non_snake_case, dead_code)]
mod stubs {
    use super::*;
    pub unsafe fn __android_log_write(_p: c_int, _t: *const c_char, _m: *const c_char) -> c_int { 0 }
    pub unsafe fn dlsym(_h: *mut c_void, _s: *const c_char) -> *mut c_void { ptr::null_mut() }
    pub unsafe fn dlclose(_h: *mut c_void) -> c_int { 0 }
    pub unsafe fn dl_iterate_phdr(_cb: unsafe extern "C" fn(*mut DlPhdrInfo, usize, *mut c_void) -> c_int, _d: *mut c_void) -> c_int { 0 }
    pub unsafe fn open(_p: *const c_char, _f: c_int) -> c_int { -1 }
    pub unsafe fn close(_fd: c_int) -> c_int { 0 }
    pub unsafe fn adrenotools_open_libvulkan(_m: c_int, _f: c_int, _t: *const c_char, _h: *const c_char, _c: *const c_char, _n: *const c_char, _r: *const c_char, _u: *mut *mut c_void) -> *mut c_void { ptr::null_mut() }
    pub unsafe fn adrenotools_set_turbo(_t: bool) {}
    pub unsafe fn SDL_SetHintWithPriority(_n: *const c_char, _v: *const c_char, _p: c_int) -> bool { false }
    pub unsafe fn SDL_ResetHint(_n: *const c_char) -> bool { false }
}
#[cfg(not(target_os = "android"))]
use stubs::*;

fn log_msg(prio: c_int, msg: &str) {
    if let Ok(c_msg) = CString::new(msg) {
        unsafe {
            __android_log_write(prio, TAG.as_ptr() as *const c_char, c_msg.as_ptr());
        }
    }
}

struct LoaderState {
    loader_handle: *mut c_void,
}

unsafe impl Send for LoaderState {}

static LOADER_LOCK: Mutex<LoaderState> = Mutex::new(LoaderState {
    loader_handle: ptr::null_mut(),
});

static TURNIP_PROC: AtomicPtr<c_void> = AtomicPtr::new(ptr::null_mut());

pub fn is_valid_soname(soname: &str) -> bool {
    !soname.is_empty() && !soname.contains('/') && !soname.contains("..")
}

pub const fn select_instance_api_version(requested: u32, loader_version: u32) -> u32 {
    if requested < VK_API_VERSION_1_1 && loader_version >= VK_API_VERSION_1_1 {
        VK_API_VERSION_1_1
    } else {
        requested
    }
}

unsafe fn query_loader_instance_version(proc: PfnVkGetInstanceProcAddr) -> u32 {
    let Some(raw) = proc(
        ptr::null_mut(),
        b"vkEnumerateInstanceVersion\0".as_ptr() as *const c_char,
    ) else {
        return VK_API_VERSION_1_0;
    };
    let enumerate: PfnVkEnumerateInstanceVersion = std::mem::transmute(raw);
    let mut version = VK_API_VERSION_1_0;
    if enumerate(&mut version) == VK_SUCCESS {
        version
    } else {
        VK_API_VERSION_1_0
    }
}

unsafe extern "C" fn create_instance_wrapper(
    create_info: *const VkInstanceCreateInfo,
    allocator: *const c_void,
    instance: *mut VkInstance,
) -> VkResult {
    let raw_proc = TURNIP_PROC.load(Ordering::Acquire);
    if raw_proc.is_null() {
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    let proc: PfnVkGetInstanceProcAddr = std::mem::transmute(raw_proc);
    let Some(create_fn) = proc(ptr::null_mut(), b"vkCreateInstance\0".as_ptr() as *const c_char)
    else {
        return VK_ERROR_INITIALIZATION_FAILED;
    };
    let real_create: PfnVkCreateInstance = std::mem::transmute(create_fn);
    if create_info.is_null() {
        return real_create(create_info, allocator, instance);
    }

    let mut patched_info = *create_info;
    let mut patched_app = if !patched_info.p_application_info.is_null() {
        *patched_info.p_application_info
    } else {
        VkApplicationInfo {
            s_type: VK_STRUCTURE_TYPE_APPLICATION_INFO,
            p_next: ptr::null(),
            p_application_name: ptr::null(),
            application_version: 0,
            p_engine_name: ptr::null(),
            engine_version: 0,
            api_version: 0,
        }
    };

    // SDL3 GPU requests Vulkan 1.0; Android 17 WSI calls Vulkan 1.1
    // vkGetPhysicalDeviceImageFormatProperties2 without a KHR fallback.
    // Only upgrade when the loaded Vulkan ICD actually supports 1.1+.
    let loader_version = query_loader_instance_version(proc);
    let selected = select_instance_api_version(patched_app.api_version, loader_version);
    if selected != patched_app.api_version {
        log_msg(
            ANDROID_LOG_INFO,
            &format!(
                "Upgrading Vulkan instance apiVersion {:#x} -> 1.1 for Android WSI compatibility",
                patched_app.api_version
            ),
        );
        patched_app.api_version = selected;
        patched_info.p_application_info = &patched_app;
        return real_create(&patched_info, allocator, instance);
    }

    real_create(create_info, allocator, instance)
}

#[no_mangle]
pub unsafe extern "C" fn vkGetInstanceProcAddr(
    instance: VkInstance,
    name: *const c_char,
) -> PfnVkVoidFunction {
    let raw_proc = TURNIP_PROC.load(Ordering::Acquire);
    if raw_proc.is_null() {
        return None;
    }
    let proc: PfnVkGetInstanceProcAddr = std::mem::transmute(raw_proc);
    if instance.is_null() && !name.is_null() && CStr::from_ptr(name).to_bytes() == b"vkCreateInstance" {
        return Some(std::mem::transmute(create_instance_wrapper as *const c_void));
    }
    // DXVK's VK_SUBOPTIMAL_KHR handling lives solely in FNA3D_Driver_D3D11.c
    // so Turnip never double-wraps device dispatch functions.
    proc(instance, name)
}

#[cfg(unix)]
struct ExpectedFileId {
    dev: u64,
    ino: u64,
}

#[cfg(unix)]
unsafe extern "C" fn check_phdr_cb(
    info: *mut DlPhdrInfo,
    _size: usize,
    data: *mut c_void,
) -> c_int {
    if info.is_null() || data.is_null() {
        return 0;
    }
    let name_ptr = (*info).dlpi_name;
    if name_ptr.is_null() {
        return 0;
    }
    let expected = &*(data as *const ExpectedFileId);
    if let Ok(path) = CStr::from_ptr(name_ptr).to_str() {
        if let Ok(meta) = fs::metadata(path) {
            if meta.dev() == expected.dev && meta.ino() == expected.ino {
                return 1;
            }
        }
    }
    0
}

#[cfg(unix)]
fn library_loaded(path: &str) -> bool {
    let Ok(meta) = fs::metadata(path) else {
        return false;
    };
    let mut expected = ExpectedFileId {
        dev: meta.dev(),
        ino: meta.ino(),
    };
    unsafe { dl_iterate_phdr(check_phdr_cb, (&mut expected as *mut ExpectedFileId).cast()) != 0 }
}

#[cfg(not(unix))]
fn library_loaded(_path: &str) -> bool {
    false
}

unsafe fn check_device(proc: PfnVkGetInstanceProcAddr, driver_path: &str) -> bool {
    let Some(create_raw) = proc(ptr::null_mut(), b"vkCreateInstance\0".as_ptr() as *const c_char)
    else {
        return false;
    };
    let create: PfnVkCreateInstance = std::mem::transmute(create_raw);

    let app_name = b"tML Pocket\0";
    let probe_api_version =
        select_instance_api_version(VK_API_VERSION_1_0, query_loader_instance_version(proc));
    let app = VkApplicationInfo {
        s_type: VK_STRUCTURE_TYPE_APPLICATION_INFO,
        p_next: ptr::null(),
        p_application_name: app_name.as_ptr() as *const c_char,
        application_version: 0,
        p_engine_name: ptr::null(),
        engine_version: 0,
        api_version: probe_api_version,
    };
    let extensions = [
        b"VK_KHR_surface\0".as_ptr() as *const c_char,
        b"VK_KHR_android_surface\0".as_ptr() as *const c_char,
    ];
    let info = VkInstanceCreateInfo {
        s_type: VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
        p_next: ptr::null(),
        flags: 0,
        p_application_info: &app,
        enabled_layer_count: 0,
        pp_enabled_layer_names: ptr::null(),
        enabled_extension_count: extensions.len() as u32,
        pp_enabled_extension_names: extensions.as_ptr(),
    };

    let mut instance: VkInstance = ptr::null_mut();
    let result = create(&info, ptr::null(), &mut instance);
    if result != VK_SUCCESS {
        log_msg(
            ANDROID_LOG_WARN,
            &format!("Turnip surface instance unavailable ({result})"),
        );
        return false;
    }

    let enumerate: Option<PfnVkEnumeratePhysicalDevices> = proc(
        instance,
        b"vkEnumeratePhysicalDevices\0".as_ptr() as *const c_char,
    )
    .map(|f| std::mem::transmute(f));
    let properties: Option<PfnVkGetPhysicalDeviceProperties> = proc(
        instance,
        b"vkGetPhysicalDeviceProperties\0".as_ptr() as *const c_char,
    )
    .map(|f| std::mem::transmute(f));
    let destroy: Option<PfnVkDestroyInstance> =
        proc(instance, b"vkDestroyInstance\0".as_ptr() as *const c_char)
            .map(|f| std::mem::transmute(f));

    let mut count = 0u32;
    let mut found = false;
    if let (Some(enum_fn), Some(props_fn)) = (enumerate, properties) {
        if enum_fn(instance, &mut count, ptr::null_mut()) == VK_SUCCESS && count > 0 {
            let mut devices = vec![ptr::null_mut(); count as usize];
            if enum_fn(instance, &mut count, devices.as_mut_ptr()) == VK_SUCCESS {
                for &dev in devices.iter().take(count as usize) {
                    let mut gpu: VkPhysicalDeviceProperties = std::mem::zeroed();
                    props_fn(dev, &mut gpu);
                    let dev_name = CStr::from_ptr(gpu.device_name.as_ptr()).to_string_lossy();
                    log_msg(
                        ANDROID_LOG_INFO,
                        &format!("Driver reports {dev_name} (vendor {:#x})", gpu.vendor_id),
                    );
                    if gpu.vendor_id == QUALCOMM_VENDOR_ID && library_loaded(driver_path) {
                        found = true;
                    }
                }
            }
        }
    }

    if let Some(destroy_fn) = destroy {
        destroy_fn(instance, ptr::null());
    }
    found
}

#[no_mangle]
pub unsafe extern "C" fn rs_turnip_prepare(
    native_dir: *const c_char,
    driver_dir: *const c_char,
    library_name: *const c_char,
) -> bool {
    if native_dir.is_null() || driver_dir.is_null() || library_name.is_null() {
        return false;
    }
    let Ok(lib_dir) = CStr::from_ptr(native_dir).to_str() else {
        return false;
    };
    let Ok(drv_dir) = CStr::from_ptr(driver_dir).to_str() else {
        return false;
    };
    let Ok(soname) = CStr::from_ptr(library_name).to_str() else {
        return false;
    };
    if !is_valid_soname(soname) {
        return false;
    }

    {
        let mut state = match LOADER_LOCK.lock() {
            Ok(g) => g,
            Err(e) => e.into_inner(),
        };
        if state.loader_handle.is_null() {
            let driver_path = if !drv_dir.is_empty() && drv_dir.ends_with('/') {
                format!("{drv_dir}{soname}")
            } else {
                format!("{drv_dir}/{soname}")
            };
            let handle = adrenotools_open_libvulkan(
                RTLD_NOW | RTLD_LOCAL,
                ADRENOTOOLS_DRIVER_CUSTOM,
                driver_dir,
                native_dir,
                driver_dir,
                library_name,
                ptr::null(),
                ptr::null_mut(),
            );
            if handle.is_null() {
                return false;
            }
            let proc_ptr = dlsym(handle, b"vkGetInstanceProcAddr\0".as_ptr() as *const c_char);
            if proc_ptr.is_null() {
                dlclose(handle);
                return false;
            }
            let proc: PfnVkGetInstanceProcAddr = std::mem::transmute(proc_ptr);
            if !check_device(proc, &driver_path) {
                dlclose(handle);
                return false;
            }
            state.loader_handle = handle;
            TURNIP_PROC.store(proc_ptr, Ordering::Release);
        }
    }

    let lib_dir = lib_dir.trim_end_matches('/');
    let Ok(loader_so) = CString::new(format!("{lib_dir}/libtml_turnip.so")) else {
        return false;
    };
    SDL_SetHintWithPriority(
        SDL_HINT_VULKAN_LIBRARY.as_ptr() as *const c_char,
        loader_so.as_ptr(),
        SDL_HINT_OVERRIDE,
    )
}

#[no_mangle]
pub unsafe extern "C" fn rs_turnip_clear_hint() {
    // Reset to NULL rather than "" because SDL3 Android_Vulkan_LoadLibrary only falls back to
    // "libvulkan.so" when SDL_GetHint(SDL_HINT_VULKAN_LIBRARY) is NULL.
    SDL_ResetHint(SDL_HINT_VULKAN_LIBRARY.as_ptr() as *const c_char);
}

#[no_mangle]
pub unsafe extern "C" fn rs_turnip_set_turbo(enabled: bool) -> bool {
    let kgsl_fd = open(b"/dev/kgsl-3d0\0".as_ptr() as *const c_char, O_RDWR);
    if kgsl_fd < 0 {
        log_msg(
            ANDROID_LOG_INFO,
            &format!(
                "GPU turbo ({}) skipped: /dev/kgsl-3d0 unavailable",
                if enabled { "on" } else { "off" }
            ),
        );
        return false;
    }
    close(kgsl_fd);
    adrenotools_set_turbo(enabled);
    log_msg(
        ANDROID_LOG_INFO,
        &format!("GPU turbo set to {}", if enabled { "on" } else { "off" }),
    );
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_driver_soname() {
        assert!(is_valid_soname("libvulkan_freedreno.so"));
        assert!(!is_valid_soname(""));
        assert!(!is_valid_soname("../libvulkan.so"));
        assert!(!is_valid_soname("sub/libvulkan.so"));
        assert!(!is_valid_soname("lib..so"));
    }

    #[test]
    fn selects_instance_api_version_based_on_loader_support() {
        assert_eq!(
            select_instance_api_version(VK_API_VERSION_1_0, VK_API_VERSION_1_0),
            VK_API_VERSION_1_0
        );
        assert_eq!(
            select_instance_api_version(VK_API_VERSION_1_0, VK_API_VERSION_1_1),
            VK_API_VERSION_1_1
        );
        let vk_1_2 = (1 << 22) | (2 << 12);
        assert_eq!(select_instance_api_version(0, vk_1_2), VK_API_VERSION_1_1);
        assert_eq!(select_instance_api_version(vk_1_2, vk_1_2), vk_1_2);
    }
}
