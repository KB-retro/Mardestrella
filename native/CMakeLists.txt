cmake_minimum_required(VERSION 3.18)
project(mardestrella LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(mardestrella SHARED
    src/And64InlineHook.cpp
    src/hooks.cpp
    src/jni_bridge.cpp
)

target_include_directories(mardestrella PRIVATE src)

target_compile_options(mardestrella PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(mardestrella PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--no-undefined
)

find_library(LOG_LIB log REQUIRED)
find_library(DL_LIB dl REQUIRED)

target_link_libraries(mardestrella PRIVATE ${LOG_LIB} ${DL_LIB})
