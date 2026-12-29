cmake_minimum_required(VERSION 3.22.1)
project("oboeneondsp" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 透過 Android Prefab 載入 Google Oboe
find_package(oboe REQUIRED CONFIG)

add_library(oboeneondsp SHARED
    dsp/NeonBiquadChain.cpp
    audio/OboeDspEngine.cpp
    JniBridge.cpp
)

target_include_directories(oboeneondsp PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/dsp
    ${CMAKE_CURRENT_SOURCE_DIR}/audio
)

# 針對 ARM 架構啟用最積極的 NEON 向量最佳化
if(${ANDROID_ABI} STREQUAL "armeabi-v7a")
    target_compile_options(oboeneondsp PRIVATE
        -O3
        -mfpu=neon-vfpv4
        -mfloat-abi=softfp
        -ffast-math
        -funroll-loops
    )
elseif(${ANDROID_ABI} STREQUAL "arm64-v8a")
    target_compile_options(oboeneondsp PRIVATE
        -O3
        -march=armv8-a+simd
        -ffast-math
        -funroll-loops
    )
else()
    target_compile_options(oboeneondsp PRIVATE -O3 -ffast-math)
endif()

find_library(log-lib log)

target_link_libraries(oboeneondsp
    oboe::oboe
    ${log-lib}
)
