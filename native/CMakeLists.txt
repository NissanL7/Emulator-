# Experimental libretro shim — enabled only with -DWITH_LIBRETRO_SHIM=ON by the Phase 3 build.
# Not wired into the default Gradle build.
cmake_minimum_required(VERSION 3.22)
project(nexus_libretro CXX)
add_library(nexus_libretro SHARED nexus_libretro.cpp)
find_library(log-lib log)
target_link_libraries(nexus_libretro ${log-lib} dl)
