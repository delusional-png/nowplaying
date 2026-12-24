cmake_minimum_required(VERSION 3.22.1)
project("nowplaying_discord")

add_library(discord_partner_sdk SHARED IMPORTED)
set_target_properties(discord_partner_sdk PROPERTIES
    IMPORTED_LOCATION "${DISCORD_SDK_DIR}/jni/${ANDROID_ABI}/libdiscord_partner_sdk.so"
    INTERFACE_INCLUDE_DIRECTORIES "${DISCORD_SDK_DIR}/prefab/modules/discord_partner_sdk/include"
)

add_library(nowplaying_discord SHARED
    discord_bridge.cpp
)

target_include_directories(nowplaying_discord PRIVATE
    "${DISCORD_SDK_DIR}/prefab/modules/discord_partner_sdk/include"
)

find_library(log-lib log)

target_link_libraries(nowplaying_discord
    discord_partner_sdk
    ${log-lib}
)
