# Kryptx accessibility checks

Use this checklist to evaluate the app against Android accessibility guidance and WCAG 2.1 AA. Conformance requires testing beyond the automated suite.

## TalkBack and Switch Access

- Move through setup, unlock, search, edit and export. Check that focus follows the visible order and returns to the right control when a dialog closes.
- Listen for the onboarding page number, selected category, password visibility state, validation errors and whether each action is enabled.
- Check that buttons have a single action, decorative icons are skipped and hidden passwords stay hidden in announcements.
- Verify that a changing verification code or countdown does not repeatedly interrupt speech.

## Touch and keyboard input

- Aim for at least 48 × 48 dp per touch target. Check the copy, show password, delete and back controls with adjacent targets.
- Use an external keyboard to reach each field and action. Confirm that a disabled action cannot fire by touch, keyboard or accessibility action.

## Contrast, scaling and motion

- Measure foreground and background contrast across light, dark and AMOLED themes. Aim for at least 4.5 to 1 for regular text and 3 to 1 for large text and essential UI graphics.
- Check that password strength, warnings and errors are understandable without color.
- Set font size to 200%, rotate the device and show the keyboard. Confirm that instructions scroll and that the action needed to proceed remains reachable.
- Try Android’s reduced animation setting. Check for essential information conveyed only through motion or flashing.

## Automated checks

`OnboardingControlsTest` exercises the compact setup flow and taps a disabled button. Shared Compose screen tests exercise field input, scrolling, navigation and validation. Run them with the other JVM tests using `./gradlew testDebugUnitTest`. Use a physical device for screen reader behavior and contrast measurements.
