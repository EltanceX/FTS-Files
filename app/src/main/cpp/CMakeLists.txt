cmake_minimum_required(VERSION 3.22.1)
project("fts_native_core" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(fts_native_core SHARED
    native_probe.cpp
    posix_fs.cpp
    search_engine.cpp
    dir_watcher.cpp
    folder_stats.cpp
    pty_session.cpp
    midi_synth.cpp
)

target_compile_options(fts_native_core PRIVATE
    -Wall
    -Wextra
    -Werror
)

find_library(log-lib log)
target_link_libraries(fts_native_core ${log-lib})
