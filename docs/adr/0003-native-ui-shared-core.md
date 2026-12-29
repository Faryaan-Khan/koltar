# 0003. Native SwiftUI and Compose over a shared core

Date: 2026-12-30 · Status: Accepted

## Context
Koltar targets iPhone and Android with the iOS 26 design language (translucent glass controls over the map) on both. Cross-platform UI toolkits draw their own imitation of glass on iOS rather than the system material, and the navigation screen is where look and smoothness matter most.

## Decision
Write the iPhone UI in SwiftUI and the Android UI in Jetpack Compose. Share logic two ways: Ferrostar's Rust core for navigation, and a Kotlin Multiplatform module for the API client, report rules, settings and string keys. One English and French string catalogue generates both platforms' string files.

## Consequences
- iOS gets the real system materials; Android gets the same look built from shared design tokens, with a solid fallback on older phones.
- Two UI codebases to keep in step, so screens are specified once in the design folder and checked on both.
- iOS builds run on macOS CI runners. Installing outside a connected Mac, TestFlight and the App Store need an Apple developer account.
