#pragma once

#include "routing/lanes/lane_way.hpp"

#include <cstdint>
#include <vector>

namespace routing::turns::lanes
{
struct LaneInfo
{
  LaneWays laneWays;
  LaneWay recommendedWay = LaneWay::None;
  /// How many adjacent identical physical lanes this entry stands for. Always 1 as parsed;
  /// CollapseLanes() merges runs of identical non-recommended lanes and stores the run length
  /// here so UIs can render one icon with a count badge.
  std::uint16_t similarLanesCount = 1;

  bool operator==(LaneInfo const & rhs) const = default;
};
using LanesInfo = std::vector<LaneInfo>;

std::string DebugPrint(LaneInfo const & laneInfo);
std::string DebugPrint(LanesInfo const & lanesInfo);
}  // namespace routing::turns::lanes
