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

import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.web.util.HtmlUtils.htmlEscape;

/**
 * What the browser shows while someone signs in: Shifting's mark over one card that says what happened, with a button when there's
 * something to do. It's drawn as the app draws its own, in the light or dark the browser asks for, and loads nothing from elsewhere.
 */
record SignInPage(Look look, String title, String text, String action)
{
    private static final String CONTACT = "https://github.com/shifting-labs/shifting/issues";
    private static final String MARK = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" aria-hidden="true">\
            <defs><linearGradient id="tile" x1=".158" y1="-.092" x2=".842" y2="1.092"><stop stop-color="#7C3AED"/><stop offset=".52" stop-color="#9A2EBE"/>\
            <stop offset="1" stop-color="#B92C90"/></linearGradient></defs><rect width="100" height="100" rx="12.121" fill="url(#tile)"/>\
            <circle cx="50" cy="50" r="31.818" fill="none" stroke="#fff" stroke-width="3.03"/>\
            <g stroke="#fff" stroke-width="3.788" stroke-linecap="round"><path d="M37.121 37.879 43.182 62.121M56.818 37.879 62.879 62.121"/>\
            <path stroke="#FACC15" d="M46.97 37.879 53.03 62.121"/></g></svg>""";
    private static final String STYLE = """
            :root { color-scheme: light dark; --page: #fff; --card: #fff; --text: #09090b; --quiet: #696973; --line: #e4e4e7; --fill: #18181b; --on-fill: #fafafa;
              --tile: #f4f4f5; --good: #1a7f37; --good-tile: #e8f2eb; --warn: #934f00; --warn-tile: #fff4d7; --bad: #e7000b; --bad-tile: #fff8f8 }
            @media (prefers-color-scheme: dark) { :root { --page: #09090b; --card: #18181b; --text: #fafafa; --quiet: #a3a3ae; --line: #2f2f31; --fill: #e4e4e7; --on-fill: #18181b;
              --tile: #27272a; --good: #7acf7e; --good-tile: #222a25; --warn: #f7bc50; --warn-tile: #2f271c; --bad: #ff6467; --bad-tile: #2d1f22 } }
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
            h1 { margin: 0; font-size: 18px; font-weight: 600; line-height: 24px }
            p { margin: 0; color: var(--quiet); overflow-wrap: anywhere; text-wrap: pretty }
            .button { margin-top: 8px; padding: 6px 12px; border-radius: 6px; background: var(--fill); color: var(--on-fill); font-weight: 500; text-align: center; text-decoration: none }
            .outline { padding: 5px 12px; border: 1px solid var(--line); background: none; color: inherit }
            .button:focus-visible { outline: 2px solid var(--text); outline-offset: 2px }
            small { margin-top: 4px; color: var(--quiet); font-size: 12px; line-height: 18px }
            """;

    /** The tile a page leads with: an icon of Lucide's, and whether it's good news. */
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
    }

    /** Hands Shifting this link by itself; the button does so again. */
    static SignInPage signedIn(String email, String link)
    {
        return new SignInPage(Look.DONE, "You’re signed in", "As " + email + ". Shifting opens by itself to finish.", """
                <a class="button" id="open" href="%s">Open Shifting</a>
                <small>Then you can close this tab.</small>
                <script>location.replace(document.getElementById('open').href)</script>
                """.formatted(escaped(link)));
    }

    /** {@code again} is the address that starts the same sign-in anew. */
    static SignInPage cancelled(String again)
    {
        return new SignInPage(Look.CANCELLED, "You’re not signed in", "Nothing changed. You can try again, or close this tab.", tryAgain(again));
    }

    static SignInPage unconfirmed(String again)
    {
        return new SignInPage(Look.UNCONFIRMED, "Google didn’t confirm your email", "Try again, or choose another Google account.", tryAgain(again));
    }

    /** Over its time, used already, or a link that isn't whole. */
    static SignInPage ended()
    {
        return new SignInPage(Look.LATER, "This sign-in has ended", "Go back to Shifting and choose Sign in again.", "");
    }

    static SignInPage tooMany()
    {
        return new SignInPage(Look.LATER, "Too many sign-ins from your network", "Try again in an hour.", "");
    }

    static SignInPage full()
    {
        return new SignInPage(Look.FULL, "Sign-up is full for now", "More people get in as we grow. Try again in a few days. Shifting works without an account.", "");
    }

    static SignInPage blocked(String email)
    {
        return new SignInPage(Look.BLOCKED, "This account is blocked", email + " can’t be used here. If that’s a mistake, contact us.",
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
                <span class="tile %s"><svg viewBox="0 0 24 24" aria-hidden="true">%s</svg></span>
                <h1>%1$s</h1>
                <p>%s</p>
                %s</section>
                </main>
                </body>
                </html>
                """.formatted(escaped(title), Base64.getEncoder().encodeToString(MARK.getBytes(UTF_8)), STYLE, MARK, look.tone, look.shape, escaped(text), action);
    }

    /** Only what HTML needs escaped; the page is UTF-8. */
    private static String escaped(String text)
    {
        return htmlEscape(text, UTF_8.name());
    }
}
