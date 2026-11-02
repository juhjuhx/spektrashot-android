#pragma once
#include "gpu.hpp"
#include "image.hpp"
#include <vector>
#include <string>
#include <cstdlib>

namespace spk {

inline bool dispatch_tiled(gpu::Gpu* gpu_dev, const char* kernel,
                           const std::vector<gpu::Arg>& args,
                           const std::vector<uint32_t>& strides,
                           const Image& shape,
                           size_t elements,
                           std::string& error,
                           const std::vector<uint32_t>& halo = {},
                           uint32_t band_row0 = 0) {
    if (!gpu_dev) return false;
    gpu::TilePlan plan;
    plan.rows = shape.h;
    plan.columns = (shape.h > 0) ? uint32_t(elements / shape.h) : uint32_t(elements);
    if (plan.columns == 0) plan.columns = 1;
    plan.band_rows = 0;
    plan.stride = strides;
    plan.halo = halo;

    const char* force_band = std::getenv("SPK_FORCE_BAND_ROWS");
    if (force_band && *force_band) {
        plan.band_rows = uint32_t(std::atoi(force_band));
    } else {
        uint64_t max_range = gpu_dev->max_storage_buffer_range();
        if (max_range > 0 && shape.h > 0 && shape.w > 0) {
            for (size_t i = 0; i < args.size() && i < strides.size(); ++i) {
                uint32_t st = strides[i];
                if (st > 0) {
                    uint64_t total_bytes = uint64_t(shape.h) * shape.w * st;
                    if (total_bytes > max_range) {
                        uint64_t row_bytes = uint64_t(shape.w) * st;
                        if (row_bytes > 0) {
                            uint32_t fit = uint32_t(max_range / row_bytes);
                            if (fit > 0 && (plan.band_rows == 0 || fit < plan.band_rows)) {
                                plan.band_rows = fit;
                            }
                        }
                    }
                }
            }
        }
    }

    if (plan.band_rows > 0 && plan.rows > plan.band_rows && plan.stride.size() == args.size()) {
        return gpu_dev->dispatch_banded(kernel, args, elements, plan, error);
    }
    if (band_row0 > 0) {
        uint32_t origin = band_row0 * plan.columns;
        return gpu_dev->dispatch_at(kernel, args, elements, origin, error);
    }
    return gpu_dev->dispatch(kernel, args, elements, error);
}

} // namespace spk
