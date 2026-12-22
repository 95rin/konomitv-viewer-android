cmake_minimum_required(VERSION 3.31)
project(viewer_caption LANGUAGES C CXX)

add_compile_options(-O2)
include(FetchContent)
set(ARIBCC_USE_EMBEDDED_FREETYPE ON CACHE BOOL "" FORCE)
FetchContent_Declare(aribcaption
    GIT_REPOSITORY https://github.com/xqq/libaribcaption.git
    GIT_TAG 4a4ef0899cd077bb2de5f79b29ea18a0dc055a49
    EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(aribcaption)

add_library(viewer_caption SHARED caption_jni.cpp)
target_compile_features(viewer_caption PRIVATE cxx_std_17)
target_link_options(viewer_caption PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(viewer_caption PRIVATE aribcaption::aribcaption log)
