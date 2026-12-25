#ifndef FNA3D_GPU_PROFILE_H
#define FNA3D_GPU_PROFILE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FNA3D_GPU_PROFILE_ABI_VERSION 1u
#define FNA3D_GL_BUFFER_RING_MAX 4u
#define FNA3D_VK_IDENTITY_SDL_PROP "tml.gpu.vulkan.identity"

typedef enum FNA3D_GPUVendor
{
	FNA3D_GPU_VENDOR_UNKNOWN = 0,
	FNA3D_GPU_VENDOR_QUALCOMM = 1,
	FNA3D_GPU_VENDOR_ARM = 2,
	FNA3D_GPU_VENDOR_POWERVR = 3,
	FNA3D_GPU_VENDOR_SAMSUNG_AMD = 4,
	FNA3D_GPU_VENDOR_HUAWEI = 5,
	FNA3D_GPU_VENDOR_INTEL = 6,
	FNA3D_GPU_VENDOR_NVIDIA = 7,
	FNA3D_GPU_VENDOR_AMD = 8,
	FNA3D_GPU_VENDOR_SOFTWARE = 9
} FNA3D_GPUVendor;

typedef enum FNA3D_GPUArchFamily
{
	FNA3D_GPU_ARCH_UNKNOWN = 0,
	FNA3D_GPU_ARCH_ADRENO_6XX = 1,
	FNA3D_GPU_ARCH_ADRENO_7XX = 2,
	FNA3D_GPU_ARCH_ADRENO_8XX = 3,
	FNA3D_GPU_ARCH_ADRENO_OTHER = 4,
	FNA3D_GPU_ARCH_MALI_MIDGARD = 5,
	FNA3D_GPU_ARCH_MALI_BIFROST = 6,
	FNA3D_GPU_ARCH_MALI_VALHALL = 7,
	FNA3D_GPU_ARCH_MALI_5TH_GEN = 8,
	FNA3D_GPU_ARCH_MALI_OTHER = 9,
	FNA3D_GPU_ARCH_POWERVR_ROGUE = 10,
	FNA3D_GPU_ARCH_POWERVR_B_SERIES = 11,
	FNA3D_GPU_ARCH_POWERVR_D_SERIES = 12,
	FNA3D_GPU_ARCH_POWERVR_OTHER = 13,
	FNA3D_GPU_ARCH_XCLIPSE_920 = 14,
	FNA3D_GPU_ARCH_XCLIPSE_940 = 15,
	FNA3D_GPU_ARCH_XCLIPSE_OTHER = 16,
	FNA3D_GPU_ARCH_MALEOON_910 = 17,
	FNA3D_GPU_ARCH_MALEOON_920 = 18,
	FNA3D_GPU_ARCH_MALEOON_OTHER = 19,
	FNA3D_GPU_ARCH_SOFTWARE = 20
} FNA3D_GPUArchFamily;

typedef enum FNA3D_GLTranslationLayer
{
	FNA3D_GL_LAYER_NONE = 0,
	FNA3D_GL_LAYER_ANGLE = 1,
	FNA3D_GL_LAYER_ZINK = 2,
	FNA3D_GL_LAYER_GL4ES = 3,
	FNA3D_GL_LAYER_MOBILEGL = 4,
	FNA3D_GL_LAYER_MOBILEGLUES = 5,
	FNA3D_GL_LAYER_SOFTWARE = 6
} FNA3D_GLTranslationLayer;

typedef enum FNA3D_VulkanDriverClass
{
	FNA3D_VK_DRIVER_UNKNOWN = 0,
	FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY = 1,
	FNA3D_VK_DRIVER_MESA_TURNIP = 2,
	FNA3D_VK_DRIVER_ARM_PROPRIETARY = 3,
	FNA3D_VK_DRIVER_MESA_PANVK = 4,
	FNA3D_VK_DRIVER_POWERVR_PROPRIETARY = 5,
	FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE = 6,
	FNA3D_VK_DRIVER_HUAWEI_MALEOON = 7,
	FNA3D_VK_DRIVER_SOFTWARE = 8
} FNA3D_VulkanDriverClass;

typedef enum FNA3D_GLBufferUploadMode
{
	FNA3D_GL_UPLOAD_MAP_ORPHAN = 0,
	FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP = 1,
	FNA3D_GL_UPLOAD_SUBDATA_ORPHAN = 2,
	FNA3D_GL_UPLOAD_BUFFER_DATA_STREAM = 3,
	FNA3D_GL_UPLOAD_RING_SUBDATA = 4
} FNA3D_GLBufferUploadMode;

typedef enum FNA3D_ProfileSource
{
	FNA3D_PROFILE_SOURCE_AUTO = 0,
	FNA3D_PROFILE_SOURCE_PROFILE_OVERRIDE = 1,
	FNA3D_PROFILE_SOURCE_ENV_OVERRIDE = 2,
	FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH = 3
} FNA3D_ProfileSource;

typedef const char *(*FNA3D_ProfileEnvFn)(const char *name, void *userdata);

typedef struct FNA3D_GLGPUInfo
{
	FNA3D_GPUVendor vendor;
	FNA3D_GPUArchFamily arch;
	FNA3D_GLTranslationLayer translationLayer;
	uint8_t isES;
	uint8_t esMajor;
	uint8_t esMinor;
	uint16_t adrenoModel;
	char vendorStr[128];
	char rendererStr[256];
	char versionStr[160];
} FNA3D_GLGPUInfo;

typedef struct FNA3D_VulkanGPUInfo
{
	uint32_t abiVersion;
	FNA3D_GPUVendor vendor;
	FNA3D_GPUArchFamily arch;
	FNA3D_VulkanDriverClass driverClass;
	uint32_t vendorID;
	uint32_t deviceID;
	uint32_t driverID;
	uint32_t driverVersion;
	uint32_t apiVersion;
	uint16_t adrenoModel;
	uint8_t hasUmaCoherentMemory;
	char deviceName[256];
	char driverName[128];
	char driverInfo[128];
} FNA3D_VulkanGPUInfo;

typedef struct FNA3D_OpenGLProfile
{
	const char *profileName;
	FNA3D_ProfileSource source;
	FNA3D_GLBufferUploadMode bufferUploadMode;
	uint8_t allowMapBufferRange;
	uint8_t allowStreamDiscard;
	uint8_t ringBufferSlots;
	uint8_t allowTextureStorage;
	uint8_t allowSamplerObjects;
	uint8_t allowDiscardTargets;
	uint8_t allowDiscardDepth;
} FNA3D_OpenGLProfile;

typedef struct FNA3D_VulkanProfile
{
	const char *profileName;
	FNA3D_ProfileSource source;
	uint8_t allowUmaDirectUpload;
	uint8_t allowColorDontCareLoadOp;
	uint8_t allowSingleSubmit;
	uint8_t allowBatchInitBarriers;
	uint8_t allowPrerotate;
} FNA3D_VulkanProfile;

/* Identification */
void FNA3D_GPUIdentification_IdentifyOpenGL(
	const char *vendorStr,
	const char *rendererStr,
	const char *versionStr,
	const char *driverHint,
	uint8_t requestedES3,
	FNA3D_GLGPUInfo *outInfo
);

void FNA3D_GPUIdentification_IdentifyVulkan(
	uint32_t vendorID,
	uint32_t deviceID,
	uint32_t driverID,
	uint32_t driverVersion,
	uint32_t apiVersion,
	const char *deviceName,
	const char *driverName,
	const char *driverInfo,
	uint8_t hasUmaCoherentMemory,
	FNA3D_VulkanGPUInfo *outInfo
);

/* Profile resolution */
void FNA3D_OpenGLProfile_Resolve(
	const FNA3D_GLGPUInfo *info,
	uint8_t hasMapBufferRangeExt,
	uint8_t hasTextureStorageExt,
	uint8_t hasSamplerObjectsExt,
	uint8_t hasInvalidateExt,
	FNA3D_ProfileEnvFn envFn,
	void *envUserdata,
	FNA3D_OpenGLProfile *outProfile
);

void FNA3D_VulkanProfile_Resolve(
	const FNA3D_VulkanGPUInfo *info,
	FNA3D_ProfileEnvFn envFn,
	void *envUserdata,
	FNA3D_VulkanProfile *outProfile
);

/* Human-readable names & log formatting */
const char *FNA3D_GPUVendor_Name(FNA3D_GPUVendor vendor);
const char *FNA3D_GPUArch_Name(FNA3D_GPUArchFamily arch);
const char *FNA3D_GLTranslationLayer_Name(FNA3D_GLTranslationLayer layer);
const char *FNA3D_VulkanDriverClass_Name(FNA3D_VulkanDriverClass driverClass);
const char *FNA3D_GLBufferUploadMode_Name(FNA3D_GLBufferUploadMode mode);
const char *FNA3D_ProfileSource_Name(FNA3D_ProfileSource source);

void FNA3D_OpenGLProfile_FormatLog(
	const FNA3D_GLGPUInfo *info,
	const FNA3D_OpenGLProfile *profile,
	char *outBuf,
	size_t outSize
);

void FNA3D_VulkanProfile_FormatLog(
	const FNA3D_VulkanGPUInfo *info,
	const FNA3D_VulkanProfile *profile,
	char *outBuf,
	size_t outSize
);

#ifdef __cplusplus
}
#endif

#endif /* FNA3D_GPU_PROFILE_H */
