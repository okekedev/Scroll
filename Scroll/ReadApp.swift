import StoreKit
import SwiftUI
import UIKit

@main
struct ReadApp: App {
    init() {
        ReviewHelper.trackLaunch()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

/// Apple's system review prompt, asked for after a real moment of use: the
/// reader finished a chapter, or saved a verse or a chapter. It waits for the
/// third such moment, spread over at least two launches or days, never fires
/// in the first launch, and asks at most once per app version. iOS decides
/// for itself whether anything is shown (at most three times a year).
@MainActor
enum ReviewHelper {
    private static let launchCountKey = "reviewLaunchCount"
    private static let successCountKey = "reviewSuccessCount"
    private static let firstSuccessLaunchKey = "reviewFirstSuccessLaunch"
    private static let firstSuccessDayKey = "reviewFirstSuccessDay"
    private static let lastPromptedVersionKey = "reviewLastPromptedVersion"

    private static let requiredSuccesses = 3

    /// How long a chapter has to be open before reaching its end counts as reading it.
    static let minimumReadingTime: TimeInterval = 20

    private static var defaults: UserDefaults { .standard }
    private static var isPending = false

    private static var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
    }

    private static var today: String {
        let day = Calendar.current.dateComponents([.year, .month, .day], from: Date())
        return "\(day.year ?? 0)-\(day.month ?? 0)-\(day.day ?? 0)"
    }

    static func trackLaunch() {
        defaults.set(defaults.integer(forKey: launchCountKey) + 1, forKey: launchCountKey)
    }

    /// Call after the reader finishes a chapter or saves a verse or chapter.
    static func trackSuccessMoment() {
        guard defaults.string(forKey: lastPromptedVersionKey) != appVersion else { return }

        let launch = defaults.integer(forKey: launchCountKey)
        let count = defaults.integer(forKey: successCountKey) + 1
        defaults.set(count, forKey: successCountKey)
        if defaults.object(forKey: firstSuccessLaunchKey) == nil {
            defaults.set(launch, forKey: firstSuccessLaunchKey)
            defaults.set(today, forKey: firstSuccessDayKey)
        }

        let spreadOut = launch > defaults.integer(forKey: firstSuccessLaunchKey)
            || today != defaults.string(forKey: firstSuccessDayKey)
        guard launch > 1, count >= requiredSuccesses, spreadOut, !isPending else { return }
        requestReview()
    }

    private static func requestReview() {
        isPending = true
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            isPending = false
            // Nothing is recorded when the moment is wrong, so the next
            // success tries again.
            guard let scene = promptableScene() else { return }
            AppStore.requestReview(in: scene)
            defaults.set(appVersion, forKey: lastPromptedVersionKey)
            // The next version starts counting from zero.
            defaults.removeObject(forKey: successCountKey)
            defaults.removeObject(forKey: firstSuccessLaunchKey)
            defaults.removeObject(forKey: firstSuccessDayKey)
        }
    }

    /// The active scene, unless a sheet, share sheet, menu or alert is up or audio is in use.
    private static func promptableScene() -> UIWindowScene? {
        guard UIApplication.shared.applicationState == .active else { return nil }
        let speech = SpeechService.shared
        let streaming = StreamingAudioService.shared
        guard !speech.isSpeaking, !speech.isPaused, !streaming.isPlaying, !streaming.isLoading else { return nil }
        guard let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }),
              let root = scene.windows.first(where: \.isKeyWindow)?.rootViewController,
              root.presentedViewController == nil else { return nil }
        return scene
    }

    /// Reset for testing (call from a debug menu if needed).
    static func resetReviewTracking() {
        for key in [launchCountKey, successCountKey, firstSuccessLaunchKey, firstSuccessDayKey, lastPromptedVersionKey] {
            defaults.removeObject(forKey: key)
        }
    }
}
