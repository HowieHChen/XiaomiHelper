cmake_minimum_required(VERSION 3.22)
project(mihelper_native LANGUAGES C CXX ASM)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "The HYOS backend requires Android arm64-v8a")
endif()

find_package(shadowhook REQUIRED CONFIG)

add_library(mihelper_native SHARED
    entry/native_entry.cpp
    core/clock.cpp
    core/log.cpp
    core/image.cpp
    core/instruction_hook.cpp
    core/memory_guard.cpp
    core/memory_reader.cpp
    core/shadowhook_loader.cpp
    core/resolve/elf_snapshot.cpp
    bridge/binder_client.cpp
    bridge/control_protocol.cpp
    targets/miuihome/home_image.cpp
    targets/miuihome/home_dart_hooks.cpp
    targets/miuihome/home_metrics.cpp
    # MinusSettings is disabled until Google Discover availability is checked.
    # targets/miuihome/minus/minus_settings.cpp
    # targets/miuihome/resolvers/minus_settings_resolver.cpp
    targets/miuihome/home_runtime.cpp
    targets/miuihome/dialog/remove_report.cpp
    targets/miuihome/dock/remove_hotseat_limit.cpp
    targets/miuihome/resolvers/hotseat_limit_resolver.cpp
    targets/miuihome/appearance/force_color_scheme.cpp
    targets/miuihome/resolvers/color_scheme_resolver.cpp
    targets/miuihome/resolvers/remove_report_resolver.cpp
    targets/miuihome/anim/disable_icon_anim.cpp
    targets/miuihome/resolvers/icon_anim_resolver.cpp
    targets/miuihome/gesture/back_gesture_haptic.cpp
    targets/miuihome/gesture/quick_switch.cpp
    targets/miuihome/gesture/quick_switch_icon.cpp
    targets/miuihome/resolvers/quick_switch_resolver.cpp
    targets/miuihome/gesture/line_gesture.cpp
    targets/miuihome/resolvers/line_gesture_resolver.cpp
    targets/miuihome/gesture/predictive_back_progress.cpp
    targets/miuihome/resolvers/predictive_back_resolver.cpp
    targets/miuihome/recent/recent_card_anim.cpp
    targets/miuihome/recent/clear_button.cpp
    targets/miuihome/recent/hide_fake_nav_bar.cpp
    targets/miuihome/recent/show_real_memory.cpp
    targets/miuihome/resolvers/real_memory_resolver.cpp
    targets/miuihome/resolvers/clear_button_resolver.cpp
    targets/miuihome/resolvers/fake_nav_bar_resolver.cpp
    targets/miuihome/resolvers/recent_card_resolver.cpp
    targets/miuihome/resolvers/back_haptic_resolver.cpp
    targets/miuihome/resolvers/back_ready_resolver.cpp)

target_include_directories(mihelper_native PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../build/generated/quickSwitch")
target_compile_features(mihelper_native PRIVATE cxx_std_20)
target_compile_options(mihelper_native PRIVATE
    -Wall -Wextra -Werror -fvisibility=hidden -fno-exceptions -fno-rtti)
target_link_options(mihelper_native PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    -Wl,-z,max-page-size=16384 -Wl,-z,relro -Wl,-z,now -Wl,--no-undefined)
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/sibling-runpath.rsp"
        "-rpath=$ORIGIN\n")
target_link_options(mihelper_native PRIVATE "-Wl,@${CMAKE_CURRENT_BINARY_DIR}/sibling-runpath.rsp")
target_link_libraries(mihelper_native PRIVATE log dl binder_ndk shadowhook::shadowhook)
