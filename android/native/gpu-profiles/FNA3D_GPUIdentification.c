#include "FNA3D_GPUProfile.h"

#include <ctype.h>
#include <string.h>

/* Khronos / PCI vendor IDs and VkDriverId values (Vulkan 1.3 spec) */
#define TML_PCI_VENDOR_AMD 0x1002u
#define TML_PCI_VENDOR_POWERVR 0x1010u
#define TML_PCI_VENDOR_NVIDIA 0x10DEu
#define TML_PCI_VENDOR_ARM 0x13B5u
#define TML_PCI_VENDOR_SAMSUNG 0x144Du
#define TML_PCI_VENDOR_HUAWEI 0x19E5u
#define TML_PCI_VENDOR_GOOGLE 0x1AE0u
#define TML_PCI_VENDOR_QUALCOMM 0x5143u
#define TML_PCI_VENDOR_INTEL 0x8086u
#define TML_PCI_VENDOR_MESA 0x10005u

#define TML_VK_DRIVER_ID_AMD_PROPRIETARY 1u
#define TML_VK_DRIVER_ID_AMD_OPEN_SOURCE 2u
#define TML_VK_DRIVER_ID_MESA_RADV 3u
#define TML_VK_DRIVER_ID_IMAGINATION_PROPRIETARY 7u
#define TML_VK_DRIVER_ID_QUALCOMM_PROPRIETARY 8u
#define TML_VK_DRIVER_ID_ARM_PROPRIETARY 9u
#define TML_VK_DRIVER_ID_GOOGLE_SWIFTSHADER 10u
#define TML_VK_DRIVER_ID_MESA_LLVMPIPE 13u
#define TML_VK_DRIVER_ID_MESA_TURNIP 18u
#define TML_VK_DRIVER_ID_SAMSUNG_PROPRIETARY 21u
#define TML_VK_DRIVER_ID_MESA_PANVK 20u

static void copy_str(char *dst, size_t dstSize, const char *src)
{
	size_t len;
	if (dst == NULL || dstSize == 0)
	{
		return;
	}
	if (src == NULL)
	{
		dst[0] = '\0';
		return;
	}
	len = strlen(src);
	if (len >= dstSize)
	{
		len = dstSize - 1;
	}
	memcpy(dst, src, len);
	dst[len] = '\0';
}

static int ascii_tolower(int c)
{
	if (c >= 'A' && c <= 'Z')
	{
		return c - 'A' + 'a';
	}
	return c;
}

static int str_contains_ci(const char *haystack, const char *needle)
{
	size_t nlen;
	const char *p;
	if (haystack == NULL || needle == NULL || needle[0] == '\0')
	{
		return 0;
	}
	nlen = strlen(needle);
	for (p = haystack; *p != '\0'; p += 1)
	{
		size_t i = 0;
		while (i < nlen && p[i] != '\0' &&
			ascii_tolower((unsigned char) p[i]) == ascii_tolower((unsigned char) needle[i]))
		{
			i += 1;
		}
		if (i == nlen)
		{
			return 1;
		}
	}
	return 0;
}

static const char *find_ci(const char *haystack, const char *needle)
{
	size_t nlen;
	const char *p;
	if (haystack == NULL || needle == NULL || needle[0] == '\0')
	{
		return NULL;
	}
	nlen = strlen(needle);
	for (p = haystack; *p != '\0'; p += 1)
	{
		size_t i = 0;
		while (i < nlen && p[i] != '\0' &&
			ascii_tolower((unsigned char) p[i]) == ascii_tolower((unsigned char) needle[i]))
		{
			i += 1;
		}
		if (i == nlen)
		{
			return p;
		}
	}
	return NULL;
}

static int parse_first_uint(const char *s, uint32_t *outVal)
{
	uint32_t val = 0;
	int found = 0;
	if (s == NULL)
	{
		return 0;
	}
	while (*s != '\0' && !isdigit((unsigned char) *s))
	{
		s += 1;
	}
	while (*s != '\0' && isdigit((unsigned char) *s))
	{
		found = 1;
		if (val < 1000000u)
		{
			val = val * 10u + (uint32_t) (*s - '0');
		}
		s += 1;
	}
	if (found && outVal != NULL)
	{
		*outVal = val;
	}
	return found;
}

static void parse_gles_version(const char *versionStr, uint8_t *outIsES, uint8_t *outMajor, uint8_t *outMinor)
{
	const char *p;
	*outIsES = 0;
	*outMajor = 0;
	*outMinor = 0;
	if (versionStr == NULL)
	{
		return;
	}
	p = find_ci(versionStr, "OpenGL ES ");
	if (p == NULL)
	{
		return;
	}
	*outIsES = 1;
	p += 10;
	while (*p != '\0' && !isdigit((unsigned char) *p))
	{
		p += 1;
	}
	if (isdigit((unsigned char) *p))
	{
		*outMajor = (uint8_t) (*p - '0');
		p += 1;
		if (*p == '.' && isdigit((unsigned char) p[1]))
		{
			*outMinor = (uint8_t) (p[1] - '0');
		}
	}
}

static FNA3D_GPUArchFamily classify_adreno(const char *text, uint16_t *outModel)
{
	const char *p = find_ci(text, "adreno");
	uint32_t model = 0;
	if (outModel != NULL)
	{
		*outModel = 0;
	}
	if (p == NULL)
	{
		return FNA3D_GPU_ARCH_ADRENO_OTHER;
	}
	if (parse_first_uint(p + 6, &model))
	{
		if (outModel != NULL && model <= 65535u)
		{
			*outModel = (uint16_t) model;
		}
		if (model >= 800u && model < 900u)
		{
			return FNA3D_GPU_ARCH_ADRENO_8XX;
		}
		if (model >= 700u && model < 800u)
		{
			return FNA3D_GPU_ARCH_ADRENO_7XX;
		}
		if (model >= 600u && model < 700u)
		{
			return FNA3D_GPU_ARCH_ADRENO_6XX;
		}
	}
	return FNA3D_GPU_ARCH_ADRENO_OTHER;
}

static FNA3D_GPUArchFamily classify_arm_mali(const char *text)
{
	const char *p;
	const char *immortalis;
	uint32_t model = 0;
	immortalis = find_ci(text, "immortalis");
	if (immortalis != NULL)
	{
		const char *g = find_ci(immortalis + 10, "g");
		if (g != NULL && isdigit((unsigned char) g[1]) && parse_first_uint(g + 1, &model))
		{
			if (model == 715u)
			{
				return FNA3D_GPU_ARCH_MALI_VALHALL;
			}
			if (model >= 720u)
			{
				return FNA3D_GPU_ARCH_MALI_5TH_GEN;
			}
		}
	}

	p = find_ci(text, "mali-t");
	if (p == NULL)
	{
		p = find_ci(text, "mali t");
	}
	if (p != NULL)
	{
		return FNA3D_GPU_ARCH_MALI_MIDGARD;
	}

	p = find_ci(text, "mali-g");
	if (p == NULL)
	{
		p = find_ci(text, "mali g");
	}
	if (p != NULL && parse_first_uint(p + 6, &model))
	{
		if (model == 620u || model == 720u || model == 725u || model >= 920u)
		{
			return FNA3D_GPU_ARCH_MALI_5TH_GEN;
		}
		if (model == 57u || model == 68u || model == 77u || model == 78u ||
			model == 310u || model == 510u || model == 610u || model == 615u ||
			model == 710u || model == 715u)
		{
			return FNA3D_GPU_ARCH_MALI_VALHALL;
		}
		if (model == 31u || model == 51u || model == 52u ||
			model == 71u || model == 72u || model == 76u)
		{
			return FNA3D_GPU_ARCH_MALI_BIFROST;
		}
	}
	return immortalis != NULL ? FNA3D_GPU_ARCH_MALI_5TH_GEN : FNA3D_GPU_ARCH_MALI_OTHER;
}

static FNA3D_GPUArchFamily classify_powervr(const char *text)
{
	if (str_contains_ci(text, "dxt") || str_contains_ci(text, "d-series"))
	{
		return FNA3D_GPU_ARCH_POWERVR_D_SERIES;
	}
	if (str_contains_ci(text, "bxm") || str_contains_ci(text, "bxe") ||
		str_contains_ci(text, "bxs") || str_contains_ci(text, "b-series"))
	{
		return FNA3D_GPU_ARCH_POWERVR_B_SERIES;
	}
	if (str_contains_ci(text, "rogue") || str_contains_ci(text, "ge8") ||
		str_contains_ci(text, "gm9") || str_contains_ci(text, "gt7") ||
		str_contains_ci(text, "axe"))
	{
		return FNA3D_GPU_ARCH_POWERVR_ROGUE;
	}
	return FNA3D_GPU_ARCH_POWERVR_OTHER;
}

static FNA3D_GPUArchFamily classify_xclipse(const char *text)
{
	const char *p = find_ci(text, "xclipse");
	uint32_t model = 0;
	if (p != NULL && parse_first_uint(p + 7, &model))
	{
		if (model >= 940u)
		{
			return FNA3D_GPU_ARCH_XCLIPSE_940;
		}
		if (model >= 920u)
		{
			return FNA3D_GPU_ARCH_XCLIPSE_920;
		}
	}
	return FNA3D_GPU_ARCH_XCLIPSE_OTHER;
}

static FNA3D_GPUArchFamily classify_maleoon(const char *text)
{
	const char *p = find_ci(text, "maleoon");
	uint32_t model = 0;
	if (p != NULL && parse_first_uint(p + 7, &model))
	{
		if (model >= 920u)
		{
			return FNA3D_GPU_ARCH_MALEOON_920;
		}
		if (model >= 910u)
		{
			return FNA3D_GPU_ARCH_MALEOON_910;
		}
	}
	return FNA3D_GPU_ARCH_MALEOON_OTHER;
}

static void identify_gpu_from_strings(
	const char *vendorStr,
	const char *rendererStr,
	FNA3D_GPUVendor *outVendor,
	FNA3D_GPUArchFamily *outArch,
	uint16_t *outAdrenoModel
) {
	*outVendor = FNA3D_GPU_VENDOR_UNKNOWN;
	*outArch = FNA3D_GPU_ARCH_UNKNOWN;
	*outAdrenoModel = 0;

	if (str_contains_ci(rendererStr, "swiftshader") ||
		str_contains_ci(rendererStr, "llvmpipe") ||
		str_contains_ci(rendererStr, "lavapipe") ||
		str_contains_ci(rendererStr, "softpipe"))
	{
		*outVendor = FNA3D_GPU_VENDOR_SOFTWARE;
		*outArch = FNA3D_GPU_ARCH_SOFTWARE;
		return;
	}
	if (str_contains_ci(rendererStr, "adreno") || str_contains_ci(rendererStr, "turnip") ||
		str_contains_ci(rendererStr, "freedreno") || str_contains_ci(vendorStr, "qualcomm"))
	{
		*outVendor = FNA3D_GPU_VENDOR_QUALCOMM;
		*outArch = classify_adreno(rendererStr, outAdrenoModel);
		return;
	}
	if (str_contains_ci(rendererStr, "xclipse") || str_contains_ci(vendorStr, "samsung"))
	{
		*outVendor = FNA3D_GPU_VENDOR_SAMSUNG_AMD;
		*outArch = classify_xclipse(rendererStr);
		return;
	}
	if (str_contains_ci(rendererStr, "mali") || str_contains_ci(rendererStr, "immortalis") ||
		str_contains_ci(rendererStr, "panvk") || str_contains_ci(vendorStr, "arm"))
	{
		*outVendor = FNA3D_GPU_VENDOR_ARM;
		*outArch = classify_arm_mali(rendererStr);
		return;
	}
	if (str_contains_ci(rendererStr, "powervr") || str_contains_ci(rendererStr, "img ") ||
		str_contains_ci(vendorStr, "imagination"))
	{
		*outVendor = FNA3D_GPU_VENDOR_POWERVR;
		*outArch = classify_powervr(rendererStr);
		return;
	}
	if (str_contains_ci(rendererStr, "maleoon") || str_contains_ci(vendorStr, "huawei"))
	{
		*outVendor = FNA3D_GPU_VENDOR_HUAWEI;
		*outArch = classify_maleoon(rendererStr);
		return;
	}
	if (str_contains_ci(vendorStr, "nvidia") || str_contains_ci(rendererStr, "nvidia") ||
		str_contains_ci(rendererStr, "tegra"))
	{
		*outVendor = FNA3D_GPU_VENDOR_NVIDIA;
		return;
	}
	if (str_contains_ci(vendorStr, "intel") || str_contains_ci(rendererStr, "intel"))
	{
		*outVendor = FNA3D_GPU_VENDOR_INTEL;
		return;
	}
	if (str_contains_ci(vendorStr, "amd") || str_contains_ci(vendorStr, "ati ") ||
		str_contains_ci(rendererStr, "radeon"))
	{
		*outVendor = FNA3D_GPU_VENDOR_AMD;
		return;
	}
}

void FNA3D_GPUIdentification_IdentifyOpenGL(
	const char *vendorStr,
	const char *rendererStr,
	const char *versionStr,
	const char *driverHint,
	uint8_t requestedES3,
	FNA3D_GLGPUInfo *outInfo
) {
	if (outInfo == NULL)
	{
		return;
	}
	memset(outInfo, 0, sizeof(*outInfo));
	copy_str(outInfo->vendorStr, sizeof(outInfo->vendorStr), vendorStr);
	copy_str(outInfo->rendererStr, sizeof(outInfo->rendererStr), rendererStr);
	copy_str(outInfo->versionStr, sizeof(outInfo->versionStr), versionStr);

	parse_gles_version(versionStr, &outInfo->isES, &outInfo->esMajor, &outInfo->esMinor);
	if (!outInfo->isES && requestedES3)
	{
		/* Compat wrappers can expose desktop GL version strings even if ES3 was requested. */
		outInfo->isES = 0;
	}

	/* Detect translation/wrapper layers FIRST so wrapped GPUs never get unsafe raw-GLES shortcuts. */
	if (str_contains_ci(driverHint, "mobileglues") ||
		str_contains_ci(rendererStr, "mobileglues") ||
		str_contains_ci(versionStr, "mobileglues"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_MOBILEGLUES;
	}
	else if (str_contains_ci(driverHint, "mobilegl") ||
		str_contains_ci(rendererStr, "mobilegl") ||
		str_contains_ci(vendorStr, "mobilegl"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_MOBILEGL;
	}
	else if (str_contains_ci(driverHint, "gl4es") ||
		str_contains_ci(rendererStr, "gl4es") ||
		str_contains_ci(versionStr, "gl4es") ||
		str_contains_ci(vendorStr, "ptitseb"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_GL4ES;
	}
	else if (str_contains_ci(driverHint, "angle") ||
		str_contains_ci(rendererStr, "angle (") ||
		str_contains_ci(rendererStr, "angle(") ||
		str_contains_ci(versionStr, "angle"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_ANGLE;
	}
	else if (str_contains_ci(driverHint, "zink") ||
		str_contains_ci(rendererStr, "zink"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_ZINK;
	}
	else if (str_contains_ci(rendererStr, "swiftshader") ||
		str_contains_ci(rendererStr, "llvmpipe") ||
		str_contains_ci(rendererStr, "softpipe"))
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_SOFTWARE;
	}
	else
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_NONE;
	}

	identify_gpu_from_strings(
		vendorStr,
		rendererStr,
		&outInfo->vendor,
		&outInfo->arch,
		&outInfo->adrenoModel
	);
	if (outInfo->vendor == FNA3D_GPU_VENDOR_SOFTWARE)
	{
		outInfo->translationLayer = FNA3D_GL_LAYER_SOFTWARE;
	}
}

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
) {
	if (outInfo == NULL)
	{
		return;
	}
	memset(outInfo, 0, sizeof(*outInfo));
	outInfo->abiVersion = FNA3D_GPU_PROFILE_ABI_VERSION;
	outInfo->vendorID = vendorID;
	outInfo->deviceID = deviceID;
	outInfo->driverID = driverID;
	outInfo->driverVersion = driverVersion;
	outInfo->apiVersion = apiVersion;
	outInfo->hasUmaCoherentMemory = hasUmaCoherentMemory ? 1u : 0u;
	copy_str(outInfo->deviceName, sizeof(outInfo->deviceName), deviceName);
	copy_str(outInfo->driverName, sizeof(outInfo->driverName), driverName);
	copy_str(outInfo->driverInfo, sizeof(outInfo->driverInfo), driverInfo);

	/* 1. Classify vendor from PCI/Khronos vendorID first, then strings */
	switch (vendorID)
	{
		case TML_PCI_VENDOR_QUALCOMM:
			outInfo->vendor = FNA3D_GPU_VENDOR_QUALCOMM;
			outInfo->arch = classify_adreno(deviceName, &outInfo->adrenoModel);
			break;
		case TML_PCI_VENDOR_ARM:
			outInfo->vendor = FNA3D_GPU_VENDOR_ARM;
			outInfo->arch = classify_arm_mali(deviceName);
			break;
		case TML_PCI_VENDOR_POWERVR:
			outInfo->vendor = FNA3D_GPU_VENDOR_POWERVR;
			outInfo->arch = classify_powervr(deviceName);
			break;
		case TML_PCI_VENDOR_SAMSUNG:
			outInfo->vendor = FNA3D_GPU_VENDOR_SAMSUNG_AMD;
			outInfo->arch = classify_xclipse(deviceName);
			break;
		case TML_PCI_VENDOR_AMD:
			if (str_contains_ci(deviceName, "xclipse"))
			{
				outInfo->vendor = FNA3D_GPU_VENDOR_SAMSUNG_AMD;
				outInfo->arch = classify_xclipse(deviceName);
			}
			else
			{
				outInfo->vendor = FNA3D_GPU_VENDOR_AMD;
			}
			break;
		case TML_PCI_VENDOR_HUAWEI:
			outInfo->vendor = FNA3D_GPU_VENDOR_HUAWEI;
			outInfo->arch = classify_maleoon(deviceName);
			break;
		case TML_PCI_VENDOR_INTEL:
			outInfo->vendor = FNA3D_GPU_VENDOR_INTEL;
			break;
		case TML_PCI_VENDOR_NVIDIA:
			outInfo->vendor = FNA3D_GPU_VENDOR_NVIDIA;
			break;
		case TML_PCI_VENDOR_GOOGLE:
		case TML_PCI_VENDOR_MESA:
			outInfo->vendor = FNA3D_GPU_VENDOR_SOFTWARE;
			outInfo->arch = FNA3D_GPU_ARCH_SOFTWARE;
			break;
		default:
			identify_gpu_from_strings(driverName, deviceName, &outInfo->vendor, &outInfo->arch, &outInfo->adrenoModel);
			break;
	}

	/* 2. Classify Vulkan driver implementation from VkDriverId + driverName fallback */
	switch (driverID)
	{
		case TML_VK_DRIVER_ID_MESA_TURNIP:
			outInfo->driverClass = FNA3D_VK_DRIVER_MESA_TURNIP;
			break;
		case TML_VK_DRIVER_ID_QUALCOMM_PROPRIETARY:
			outInfo->driverClass = FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY;
			break;
		case TML_VK_DRIVER_ID_MESA_PANVK:
			outInfo->driverClass = FNA3D_VK_DRIVER_MESA_PANVK;
			break;
		case TML_VK_DRIVER_ID_ARM_PROPRIETARY:
			outInfo->driverClass = FNA3D_VK_DRIVER_ARM_PROPRIETARY;
			break;
		case TML_VK_DRIVER_ID_IMAGINATION_PROPRIETARY:
			outInfo->driverClass = FNA3D_VK_DRIVER_POWERVR_PROPRIETARY;
			break;
		case TML_VK_DRIVER_ID_SAMSUNG_PROPRIETARY:
			outInfo->driverClass = FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE;
			break;
		case TML_VK_DRIVER_ID_GOOGLE_SWIFTSHADER:
		case TML_VK_DRIVER_ID_MESA_LLVMPIPE:
			outInfo->driverClass = FNA3D_VK_DRIVER_SOFTWARE;
			outInfo->vendor = FNA3D_GPU_VENDOR_SOFTWARE;
			outInfo->arch = FNA3D_GPU_ARCH_SOFTWARE;
			break;
		default:
			if (str_contains_ci(driverName, "turnip") || str_contains_ci(deviceName, "turnip"))
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_MESA_TURNIP;
			}
			else if (str_contains_ci(driverName, "panvk") || str_contains_ci(deviceName, "panvk"))
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_MESA_PANVK;
			}
			else if (str_contains_ci(driverName, "swiftshader") || str_contains_ci(driverName, "llvmpipe") ||
				str_contains_ci(deviceName, "swiftshader") || str_contains_ci(deviceName, "llvmpipe"))
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_SOFTWARE;
				outInfo->vendor = FNA3D_GPU_VENDOR_SOFTWARE;
				outInfo->arch = FNA3D_GPU_ARCH_SOFTWARE;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_QUALCOMM)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_ARM)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_ARM_PROPRIETARY;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_POWERVR)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_POWERVR_PROPRIETARY;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_SAMSUNG_AMD)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_HUAWEI)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_HUAWEI_MALEOON;
			}
			else if (outInfo->vendor == FNA3D_GPU_VENDOR_SOFTWARE)
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_SOFTWARE;
			}
			else
			{
				outInfo->driverClass = FNA3D_VK_DRIVER_UNKNOWN;
			}
			break;
	}
}

const char *FNA3D_GPUVendor_Name(FNA3D_GPUVendor vendor)
{
	switch (vendor)
	{
		case FNA3D_GPU_VENDOR_QUALCOMM: return "Qualcomm";
		case FNA3D_GPU_VENDOR_ARM: return "ARM";
		case FNA3D_GPU_VENDOR_POWERVR: return "PowerVR";
		case FNA3D_GPU_VENDOR_SAMSUNG_AMD: return "SamsungXclipse";
		case FNA3D_GPU_VENDOR_HUAWEI: return "HuaweiMaleoon";
		case FNA3D_GPU_VENDOR_INTEL: return "Intel";
		case FNA3D_GPU_VENDOR_NVIDIA: return "NVIDIA";
		case FNA3D_GPU_VENDOR_AMD: return "AMD";
		case FNA3D_GPU_VENDOR_SOFTWARE: return "Software";
		default: return "Unknown";
	}
}

const char *FNA3D_GPUArch_Name(FNA3D_GPUArchFamily arch)
{
	switch (arch)
	{
		case FNA3D_GPU_ARCH_ADRENO_6XX: return "Adreno6xx";
		case FNA3D_GPU_ARCH_ADRENO_7XX: return "Adreno7xx";
		case FNA3D_GPU_ARCH_ADRENO_8XX: return "Adreno8xx";
		case FNA3D_GPU_ARCH_ADRENO_OTHER: return "Adreno";
		case FNA3D_GPU_ARCH_MALI_MIDGARD: return "MaliMidgard";
		case FNA3D_GPU_ARCH_MALI_BIFROST: return "MaliBifrost";
		case FNA3D_GPU_ARCH_MALI_VALHALL: return "MaliValhall";
		case FNA3D_GPU_ARCH_MALI_5TH_GEN: return "Mali5thGen";
		case FNA3D_GPU_ARCH_MALI_OTHER: return "Mali";
		case FNA3D_GPU_ARCH_POWERVR_ROGUE: return "PowerVRRogue";
		case FNA3D_GPU_ARCH_POWERVR_B_SERIES: return "PowerVRBSeries";
		case FNA3D_GPU_ARCH_POWERVR_D_SERIES: return "PowerVRDSeries";
		case FNA3D_GPU_ARCH_POWERVR_OTHER: return "PowerVR";
		case FNA3D_GPU_ARCH_XCLIPSE_920: return "Xclipse920";
		case FNA3D_GPU_ARCH_XCLIPSE_940: return "Xclipse940+";
		case FNA3D_GPU_ARCH_XCLIPSE_OTHER: return "Xclipse";
		case FNA3D_GPU_ARCH_MALEOON_910: return "Maleoon910";
		case FNA3D_GPU_ARCH_MALEOON_920: return "Maleoon920";
		case FNA3D_GPU_ARCH_MALEOON_OTHER: return "Maleoon";
		case FNA3D_GPU_ARCH_SOFTWARE: return "Software";
		default: return "Generic";
	}
}

const char *FNA3D_GLTranslationLayer_Name(FNA3D_GLTranslationLayer layer)
{
	switch (layer)
	{
		case FNA3D_GL_LAYER_NONE: return "Native";
		case FNA3D_GL_LAYER_ANGLE: return "ANGLE";
		case FNA3D_GL_LAYER_ZINK: return "Zink";
		case FNA3D_GL_LAYER_GL4ES: return "GL4ES";
		case FNA3D_GL_LAYER_MOBILEGL: return "MobileGL";
		case FNA3D_GL_LAYER_MOBILEGLUES: return "MobileGlues";
		case FNA3D_GL_LAYER_SOFTWARE: return "Software";
		default: return "Unknown";
	}
}

const char *FNA3D_VulkanDriverClass_Name(FNA3D_VulkanDriverClass driverClass)
{
	switch (driverClass)
	{
		case FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY: return "QualcommProp";
		case FNA3D_VK_DRIVER_MESA_TURNIP: return "Turnip";
		case FNA3D_VK_DRIVER_ARM_PROPRIETARY: return "ArmProp";
		case FNA3D_VK_DRIVER_MESA_PANVK: return "PanVK";
		case FNA3D_VK_DRIVER_POWERVR_PROPRIETARY: return "PowerVRProp";
		case FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE: return "XclipseProp";
		case FNA3D_VK_DRIVER_HUAWEI_MALEOON: return "MaleoonProp";
		case FNA3D_VK_DRIVER_SOFTWARE: return "Software";
		default: return "Unknown";
	}
}

const char *FNA3D_GLBufferUploadMode_Name(FNA3D_GLBufferUploadMode mode)
{
	switch (mode)
	{
		case FNA3D_GL_UPLOAD_MAP_ORPHAN: return "MapOrphan";
		case FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP: return "StreamDiscardMap";
		case FNA3D_GL_UPLOAD_SUBDATA_ORPHAN: return "SubDataOrphan";
		case FNA3D_GL_UPLOAD_BUFFER_DATA_STREAM: return "BufferDataStream";
		case FNA3D_GL_UPLOAD_RING_SUBDATA: return "RingSubData";
		default: return "Unknown";
	}
}

const char *FNA3D_ProfileSource_Name(FNA3D_ProfileSource source)
{
	switch (source)
	{
		case FNA3D_PROFILE_SOURCE_AUTO: return "auto";
		case FNA3D_PROFILE_SOURCE_PROFILE_OVERRIDE: return "profile_override";
		case FNA3D_PROFILE_SOURCE_ENV_OVERRIDE: return "env_override";
		case FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH: return "compat_killswitch";
		default: return "unknown";
	}
}
