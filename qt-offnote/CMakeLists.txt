cmake_minimum_required(VERSION 3.21)
# The single source of the desktop version: app, About page, app.rc and installer.nsi.
project(OffnoteQt VERSION 0.4.0 LANGUAGES CXX RC)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_AUTORCC ON)
find_package(Qt6 REQUIRED COMPONENTS Widgets)
find_package(yaml-cpp REQUIRED)
configure_file(version.h.in "${CMAKE_CURRENT_BINARY_DIR}/version.h" @ONLY)
configure_file(version.nsh.in "${CMAKE_CURRENT_BINARY_DIR}/version.nsh" @ONLY)

# Config, routing, SQLite outbox and delivery: no widgets, shared by the app and the tests.
# qrlogin (sign-in link) and qr/qrcodegen (QR matrix) carry the phone sign-in code.
add_library(offnote_core STATIC
    appearance.cpp config.cpp router.cpp shortcut.cpp store.cpp delivery.cpp draft.cpp qrlogin.cpp qr/qrcodegen.cpp sync.cpp secstore.cpp)
target_link_libraries(offnote_core PUBLIC Qt6::Core yaml-cpp::yaml-cpp sqlite3 winhttp crypt32)

add_library(offnote_ui STATIC settingswindow.cpp theme.cpp)
target_link_libraries(offnote_ui PUBLIC offnote_core Qt6::Widgets)
target_include_directories(offnote_ui PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
add_executable(OffnoteQt WIN32 main.cpp resources.qrc app.rc)
target_link_libraries(OffnoteQt PRIVATE offnote_ui)
target_include_directories(OffnoteQt PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")

add_executable(OffnoteQtTests tests/core_tests.cpp)
target_link_libraries(OffnoteQtTests PRIVATE offnote_core)
# Shared golden vectors at the repository root (spec/vectors/), read by the core tests.
target_compile_definitions(OffnoteQtTests PRIVATE OFFNOTE_SPEC_DIR="${CMAKE_CURRENT_SOURCE_DIR}/../spec")
enable_testing()
add_test(NAME core COMMAND OffnoteQtTests)

add_executable(OffnoteHighlighterTests tests/highlighter_tests.cpp)
target_link_libraries(OffnoteHighlighterTests PRIVATE offnote_core Qt6::Gui)
add_test(NAME highlighter COMMAND OffnoteHighlighterTests)

add_executable(OffnoteAppearanceTests tests/appearance_tests.cpp)
target_link_libraries(OffnoteAppearanceTests PRIVATE offnote_ui)
add_test(NAME appearance COMMAND OffnoteAppearanceTests)
