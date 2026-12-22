/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.collect.ImmutableMap;

import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;
import static org.springframework.web.util.HtmlUtils.htmlEscape;

/**
 * What the browser shows while someone signs in: Shifting's mark over one card, where they pick whom to sign in with, or that says
 * what happened, with a button when there's something to do. It's drawn as the app draws its own, in the light or dark the browser
 * asks for, and loads nothing from elsewhere.
 */
record SignInPage(Optional<Look> look, String title, String text, String action)
{
    private static final String CONTACT = "https://github.com/shifting-labs/shifting/issues";
    private static final String MARK = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" aria-hidden="true">\
            <defs><linearGradient id="tile" x1=".158" y1="-.092" x2=".842" y2="1.092"><stop stop-color="#7C3AED"/><stop offset=".52" stop-color="#9A2EBE"/>\
            <stop offset="1" stop-color="#B92C90"/></linearGradient></defs><rect width="100" height="100" rx="12.121" fill="url(#tile)"/>\
            <circle cx="50" cy="50" r="31.818" fill="none" stroke="#fff" stroke-width="3.03"/>\
            <g stroke="#fff" stroke-width="3.788" stroke-linecap="round"><path d="M37.121 37.879 43.182 62.121M56.818 37.879 62.879 62.121"/>\
            <path stroke="#FACC15" d="M46.97 37.879 53.03 62.121"/></g></svg>""";
    private static final String GOOGLE = """
            <svg viewBox="0 0 24 24" aria-hidden="true">\
            <path fill="#4285F4" d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92a5.06 5.06 0 0 1-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"/>\
            <path fill="#34A853" d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84A11 11 0 0 0 12 23z"/>\
            <path fill="#FBBC05" d="M5.84 14.09a6.6 6.6 0 0 1 0-4.18V7.07H2.18a11 11 0 0 0 0 9.86z"/>\
            <path fill="#EA4335" d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15A10.9 10.9 0 0 0 12 1 11 11 0 0 0 2.18 7.07l3.66 2.84C6.71 7.31 9.14 5.38 12 5.38z"/></svg>""";
    private static final String GITHUB = """
            <svg viewBox="0 0 24 24" aria-hidden="true">\
            <path fill="currentColor" d="M12 .3a12 12 0 0 0-3.8 \
            23.38c.6.12.83-.26.83-.57l-.02-2.04c-3.34.72-4.04-1.61-4.04-1.61-.55-1.39-1.34-1.76-1.34-1.76-1.08-.74.09-.73.09-.73 1.2.09 1.84 1.24 1.84 1.24 1.07 1.83 2.8 \
            1.3 3.49 1 .1-.78.42-1.3.76-1.6-2.67-.31-5.47-1.34-5.47-5.93 0-1.31.47-2.38 1.24-3.22-.14-.3-.54-1.52.1-3.18 0 0 1-.32 3.3 1.23a11.5 11.5 0 0 1 6 0c2.28-1.55 \
            3.29-1.23 3.29-1.23.64 1.66.24 2.88.12 3.18a4.65 4.65 0 0 1 1.23 3.22c0 4.61-2.8 5.63-5.48 5.92.42.36.81 1.1.81 2.22l-.01 3.29c0 .31.2.69.82.57A12 12 0 0 0 12 \
            .3"/></svg>""";
    /** Each provider's own mark, by its name in addresses: Google's in its colors, GitHub's in the text's. */
    private static final ImmutableMap<String, String> MARKS = ImmutableMap.of("google", GOOGLE, "github", GITHUB);
    private static final String STYLE = """
            :root { color-scheme: light dark; --page: #fff; --card: #fff; --text: #09090b; --quiet: #696973; --line: #e4e4e7; --fill: #18181b; --on-fill: #fafafa;
              --outline: #e4e4e7; --raised: #fff; --tile: #f4f4f5;
              --good: #1a7f37; --good-tile: #e8f2eb; --warn: #934f00; --warn-tile: #fff4d7; --bad: #e7000b; --bad-tile: #fff8f8 }
            @media (prefers-color-scheme: dark) { :root { --page: #09090b; --card: #18181b; --text: #fafafa; --quiet: #a3a3ae; --line: #2f2f31; --fill: #e4e4e7; --on-fill: #18181b;
              --outline: #434346; --raised: #222225; --tile: #27272a;
              --good: #7acf7e; --good-tile: #222a25; --warn: #f7bc50; --warn-tile: #2f271c; --bad: #ff6467; --bad-tile: #2d1f22 } }
            * { box-sizing: border-box }
            body { margin: 0; padding: 96px 16px 32px; background: var(--page); color: var(--text); font: 14px/20px Geist, ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif }
            main { max-width: 400px; margin: 0 auto }
            .mark { display: flex; align-items: center; gap: 8px; margin-bottom: 16px; font-size: 16px; font-weight: 600; line-height: 24px }
            .mark svg { width: 24px; height: 24px }
            .card { display: grid; gap: 8px; padding: 20px; border: 1px solid var(--line); border-radius: 14px; background: var(--card);
              box-shadow: 0 1px 3px rgb(0 0 0 / .1), 0 1px 2px -1px rgb(0 0 0 / .1) }
            .tile { display: flex; align-items: center; justify-content: center; width: 32px; height: 32px; margin-bottom: 4px; border-radius: 6px }
            .tile svg { width: 16px; height: 16px; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round }
            .plain { border: 1px solid var(--line); background: var(--tile) }
            .good { background: var(--good-tile); color: var(--good) }
            .warn { background: var(--warn-tile); color: var(--warn) }
            .bad { background: var(--bad-tile); color: var(--bad) }
            h1, p { margin: 0; overflow-wrap: anywhere }
            h1 { font-size: 18px; font-weight: 600; line-height: 24px }
            p { color: var(--quiet); text-wrap: pretty }
            .button { display: flex; align-items: center; justify-content: center; gap: 6px; margin-top: 8px; padding: 6px 12px; border-radius: 6px; background: var(--fill);
              color: var(--on-fill); font-weight: 500; text-decoration: none }
            .button + .button { margin-top: 0 }
            .button svg { width: 16px; height: 16px }
            .outline { padding: 5px 12px; border: 1px solid var(--outline); background: var(--raised); box-shadow: 0 1px 2px rgb(0 0 0 / .05); color: inherit }
            .outline:hover { background: var(--tile) }
            .button:focus-visible { outline: 2px solid var(--text); outline-offset: 2px }
            small { margin-top: 4px; color: var(--quiet); font-size: 12px; line-height: 18px }
            """;

    /** The tile a page that says what happened leads with: an icon of Lucide's, and whether it's good news. */
    enum Look
    {
        DONE("good", "<path d=\"M20 6 9 17l-5-5\"/>"),
        CANCELLED("plain", "<circle cx=\"12\" cy=\"12\" r=\"10\"/><path d=\"m15 9-6 6M9 9l6 6\"/>"),
        UNCONFIRMED("warn", "<circle cx=\"12\" cy=\"12\" r=\"10\"/><path d=\"M12 8v4M12 16h.01\"/>"),
        LATER("warn", "<circle cx=\"12\" cy=\"12\" r=\"10\"/><path d=\"M12 6v6l4 2\"/>"),
        FULL("warn", "<path d=\"M18 21a8 8 0 0 0-16 0\"/><circle cx=\"10\" cy=\"8\" r=\"5\"/><path d=\"M22 20c0-3.37-2-6.5-4-8a5 5 0 0 0-.45-8.3\"/>"),
        BLOCKED("bad", "<circle cx=\"12\" cy=\"12\" r=\"10\"/><path d=\"M4.929 4.929 19.07 19.071\"/>");

        private final String tone;
        private final String shape;

        Look(String tone, String shape)
        {
            this.tone = tone;
            this.shape = shape;
        }

        String tile()
        {
            return "<span class=\"tile %s\"><svg viewBox=\"0 0 24 24\" aria-hidden=\"true\">%s</svg></span>\n".formatted(tone, shape);
        }
    }

    /** New here or not, a person picks whom to sign in with, for the device whose key has this hash. */
    static SignInPage choose(String server, String keyHash, Map<String, SignInProvider> providers)
    {
        String buttons = providers.entrySet().stream()
                .map(provider -> "<a class=\"button outline\" href=\"/sign-in?key=%s&amp;with=%s\">%sContinue with %s</a>\n"
                        .formatted(keyHash, provider.getKey(), MARKS.get(provider.getKey()), provider.getValue().name()))
                .collect(joining());
        return new SignInPage(Optional.empty(), "Sign in to " + server, "New here? " + (providers.size() > 1 ? "Either one" : "Signing in") + " makes your account.",
                buttons + "<small>Shifting never sees your password.</small>\n");
    }

    /** Hands Shifting this link by itself; the button does so again. */
    static SignInPage signedIn(String email, String link)
    {
        return new SignInPage(Optional.of(Look.DONE), "You’re signed in", "As " + email + ". Shifting opens by itself to finish.", """
                <a class="button" id="open" href="%s">Open Shifting</a>
                <small>Then you can close this tab.</small>
                <script>location.replace(document.getElementById('open').href)</script>
                """.formatted(escaped(link)));
    }

    /** {@code again} is the address that starts the same sign-in anew. */
    static SignInPage cancelled(String again)
    {
        return new SignInPage(Optional.of(Look.CANCELLED), "You’re not signed in", "Nothing changed. You can try again, or close this tab.", tryAgain(again));
    }

    static SignInPage unconfirmed(SignInProvider provider, String again)
    {
        return new SignInPage(Optional.of(Look.UNCONFIRMED), provider.name() + " didn’t confirm your email", provider.advice(), tryAgain(again));
    }

    /** Over its time, used already, or a link that isn't whole. */
    static SignInPage ended()
    {
        return new SignInPage(Optional.of(Look.LATER), "This sign-in has ended", "Go back to Shifting and choose Sign in again.", "");
    }

    static SignInPage tooMany()
    {
        return new SignInPage(Optional.of(Look.LATER), "Too many sign-ins from your network", "Try again in an hour.", "");
    }

    static SignInPage full()
    {
        return new SignInPage(Optional.of(Look.FULL), "Sign-up is full for now", "More people get in as we grow. Try again in a few days. Shifting works without an account.", "");
    }

    static SignInPage blocked(String email)
    {
        return new SignInPage(Optional.of(Look.BLOCKED), "This account is blocked", email + " can’t be used here. If that’s a mistake, contact us.",
                "<a class=\"button outline\" href=\"" + CONTACT + "\">Contact us</a>\n");
    }

    private static String tryAgain(String address)
    {
        return "<a class=\"button\" href=\"" + escaped(address) + "\">Try again</a>\n";
    }

    String html()
    {
        return """
                <!doctype html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%s</title>
                <link rel="icon" href="data:image/svg+xml;base64,%s">
                <style>
                %s</style>
                </head>
                <body>
                <main>
                <div class="mark">%sShifting</div>
                <section class="card">
                %s<h1>%1$s</h1>
                <p>%s</p>
                %s</section>
                </main>
                </body>
                </html>
                """.formatted(escaped(title), Base64.getEncoder().encodeToString(MARK.getBytes(UTF_8)), STYLE, MARK,
                look.map(Look::tile).orElse(""), escaped(text), action);
    }

    /** Only what HTML needs escaped; the page is UTF-8. */
    private static String escaped(String text)
    {
        return htmlEscape(text, UTF_8.name());
    }
}
