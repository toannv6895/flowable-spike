package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.comments.domain.CommentBodySanitizer;
import com.example.spike.comments.domain.CommentBodySanitizer.SanitizedBody;
import org.junit.jupiter.api.Test;

/**
 * Allowlist sanitizer for rich-text comment bodies: stored HTML may
 * only carry p/br/strong/em/u/ul/ol/li/a with an http(s) href, and
 * the plain-text extract feeds mentions/search/notifications.
 */
class CommentBodySanitizerTest {

    private final CommentBodySanitizer sanitizer =
            new CommentBodySanitizer();

    @Test
    void keepsAllowlistedMarkupAndExtractsText() {
        SanitizedBody result = sanitizer.sanitize(
                "<p>Chào <strong>anh</strong> <em>em</em> <u>u</u></p>"
                        + "<ul><li>một</li><li>hai<br>ba</li></ul>"
                        + "<ol><li>x</li></ol>"
                        + "<p><a href=\"https://example.com/a?b=1&amp;c=2\">"
                        + "liên kết</a></p>");
        assertThat(result.html()).isEqualTo(
                "<p>Chào <strong>anh</strong> <em>em</em> <u>u</u></p>"
                        + "<ul><li>một</li><li>hai<br>ba</li></ul>"
                        + "<ol><li>x</li></ol>"
                        + "<p><a href=\"https://example.com/a?b=1&amp;c=2\">"
                        + "liên kết</a></p>");
        assertThat(result.text()).isEqualTo(
                "Chào anh em u\nmột\nhai\nba\nx\nliên kết");
    }

    @Test
    void normalizesBoldItalicAndBalancesTags() {
        SanitizedBody result = sanitizer.sanitize(
                "<p><b>đậm <i>nghiêng</b> lệch</i><p>đoạn hai");
        assertThat(result.html()).isEqualTo(
                "<p><strong>đậm <em>nghiêng</em></strong> lệch</p>"
                        + "<p>đoạn hai</p>");
        assertThat(result.text()).isEqualTo("đậm nghiêng lệch\nđoạn hai");
        assertThat(sanitizer.sanitize("a</strong>b").html())
                .isEqualTo("ab");
        assertThat(sanitizer.sanitize(
                "<ul><li>một<li>hai</ul>").html())
                .isEqualTo("<ul><li>một</li><li>hai</li></ul>");
    }

    @Test
    void dropsScriptStyleIframeWithContentAndStripsOtherTags() {
        SanitizedBody result = sanitizer.sanitize(
                "<p>trước</p><script>alert(1)</script>"
                        + "<style>p{color:red}</style>"
                        + "<iframe src=\"https://evil.example\">khung</iframe>"
                        + "<div onclick=\"x()\"><span>giữ text</span></div>"
                        + "<img src=x onerror=\"alert(2)\">"
                        + "<svg><a href=\"javascript:alert(3)\">"
                        + "<text>x</text></a></svg>"
                        + "<!-- bình luận --><p>sau</p>");
        assertThat(result.html())
                .isEqualTo("<p>trước</p>giữ text<p>sau</p>");
        assertThat(result.text()).isEqualTo("trước\ngiữ text\nsau");
        assertThat(result.html()).doesNotContain(
                "script", "alert", "onerror", "onclick", "iframe", "svg");
    }

    @Test
    void unclosedDropElementSwallowsRest() {
        assertThat(sanitizer.sanitize("<p>ok</p><script>alert(1)")
                .html()).isEqualTo("<p>ok</p>");
        assertThat(sanitizer.sanitize(
                "<script><script></script>alert(1)</script><p>ok</p>")
                .html()).isEqualTo("<p>ok</p>");
    }

    @Test
    void onlyHttpHttpsHrefsSurvive() {
        String[] rejected = {
                "javascript:alert(1)", "JaVaScRiPt:alert(1)",
                "&#106;avascript:alert(1)", "java&Tab;script:alert(1)",
                " data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==",
                "//evil.example/x", "/relative/path", "mailto:a@b.example",
                "ftp://example.com/x", "https://", "https:///path",
                "vbscript:msgbox(1)", "file:///etc/passwd"};
        for (String href : rejected) {
            SanitizedBody result = sanitizer.sanitize(
                    "<a href=\"" + href + "\">nhấn</a>");
            assertThat(result.html())
                    .as("href %s must be dropped", href)
                    .isEqualTo("<a>nhấn</a>");
            assertThat(result.text()).isEqualTo("nhấn");
        }
        assertThat(sanitizer.sanitize(
                "<a href='http://example.com'>x</a>").html())
                .isEqualTo("<a href=\"http://example.com\">x</a>");
        assertThat(sanitizer.sanitize(
                "<a href=https://example.com/x target=\"_blank\" "
                        + "rel=\"opener\" onclick=\"evil()\">x</a>").html())
                .isEqualTo("<a href=\"https://example.com/x\">x</a>");
        // First href wins, as in browsers: a safe first href is kept,
        // a dangerous first href cannot be laundered by a second one.
        assertThat(sanitizer.sanitize(
                "<a href=\"https://example.com\" "
                        + "href=\"javascript:alert(1)\">x</a>").html())
                .isEqualTo("<a href=\"https://example.com\">x</a>");
        assertThat(sanitizer.sanitize(
                "<a href=\"javascript:alert(1)\" "
                        + "href=\"https://example.com\">x</a>").html())
                .isEqualTo("<a>x</a>");
        // data-href is not href.
        assertThat(sanitizer.sanitize(
                "<a data-href=\"https://example.com\">x</a>").html())
                .isEqualTo("<a>x</a>");
    }

    @Test
    void stripsAllOtherAttributesAndEscapesText() {
        SanitizedBody result = sanitizer.sanitize(
                "<p class=\"x\" style=\"color:red\" onmouseover=\"e()\">"
                        + "1 &lt; 2 &amp; 3 &gt; 2 \"trích\" &unknown;</p>"
                        + "<strong title=\"&quot;onmouseover=&quot;\">đậm</strong>");
        assertThat(result.html()).isEqualTo(
                "<p>1 &lt; 2 &amp; 3 &gt; 2 \"trích\" &amp;unknown;</p>"
                        + "<strong>đậm</strong>");
        assertThat(result.text())
                .isEqualTo("1 < 2 & 3 > 2 \"trích\" &unknown;\nđậm");
    }

    @Test
    void mentionInHrefIsNotText() {
        SanitizedBody result = sanitizer.sanitize(
                "<p>xem <a href=\"https://example.com/@someone\">tại đây</a>"
                        + " @realuser</p>");
        assertThat(result.text()).isEqualTo("xem tại đây @realuser");
    }

    @Test
    void emptyAndMarkupOnlyBodiesExtractNoText() {
        assertThat(sanitizer.sanitize(null).text()).isEmpty();
        assertThat(sanitizer.sanitize("").text()).isEmpty();
        assertThat(sanitizer.sanitize(
                "<p></p><p>  </p><br><script>x</script>").text())
                .isEmpty();
        assertThat(sanitizer.sanitize("text thuần").html())
                .isEqualTo("text thuần");
    }
}
