package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JmapMailboxTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Address AUTHOR = new Address("张伟", "zhangwei@flowoa.test");
    private static final Address RECEIVER = new Address("王芳", "wangfang@flowoa.test");
    private static final Letter EDIT = new Letter("old", List.of(RECEIVER), List.of(), "排期", "周四",
            List.of(new Attachment("blob", "计划.txt", "text/plain", 9)));
    private final JmapClient client = mock(JmapClient.class);
    private final JmapMailbox mailbox = new JmapMailbox(client);

    @BeforeEach
    void setup() throws Exception {
        when(client.sender()).thenReturn(AUTHOR);
        when(client.call(eq("Mailbox/get"), anyMap())).thenReturn(JSON.readTree("""
                {"list":[{"role":"sent","id":"s"},{"role":"inbox","id":"i","unreadEmails":2},
                         {"role":"drafts","id":"d","totalEmails":3}]}
                """));
    }

    @Test
    void inboxCheckReadsOnlyTheLatestSummaryAndFolderCounters() throws Exception {
        when(client.call(eq("Email/query"), anyMap())).thenAnswer(call -> {
            JsonNode args = JSON.valueToTree(call.getArgument(1, Map.class));
            assertThat(args.at("/filter/inMailbox").asText()).isEqualTo("i");
            assertThat(args.path("position").asInt()).isZero();
            assertThat(args.path("limit").asInt()).isOne();
            assertThat(args.at("/sort/0/isAscending").asBoolean(true)).isFalse();
            return JSON.readTree("{\"total\":37,\"ids\":[\"new\"]}");
        });
        when(client.call(eq("Email/get"), anyMap())).thenAnswer(call -> {
            JsonNode args = JSON.valueToTree(call.getArgument(1, Map.class));
            assertThat(args.path("properties").toString()).doesNotContain("bodyValues");
            return JSON.readTree("{\"list\":[{\"id\":\"new\",\"mailboxIds\":{\"i\":true}}]}");
        });
        Page page = mailbox.list("inbox", "", 0, 1);
        assertThat(page.messages()).extracting(Message::id).containsExactly("new");
        assertThat(page.total()).isEqualTo(37);
        assertThat(page.unread()).isEqualTo(2);
        assertThat(page.drafts()).isEqualTo(3);
        verify(client, never()).call(eq("Email/set"), anyMap());
    }

    @Test
    void filtersChineseSummariesThenPaginatesWithoutFetchingBodies() throws Exception {
        when(client.call(eq("Email/query"), anyMap())).thenReturn(JSON.readTree("""
                {"total":3,"ids":["a","b","c"]}
                """));
        when(client.call(eq("Email/get"), anyMap())).thenAnswer(call -> {
            JsonNode args = JSON.valueToTree(call.getArgument(1, Map.class));
            assertThat(args.path("properties").toString()).doesNotContain("bodyValues");
            return JSON.readTree("""
                    {"list":[{"id":"a","subject":"请回复王芳","mailboxIds":{"i":true}},
                             {"id":"b","subject":"通知","mailboxIds":{"i":true}},
                             {"id":"c","from":[{"name":"王芳","email":"wangfang@flowoa.test"}],
                              "mailboxIds":{"i":true},"keywords":{"$seen":true}}]}
                    """);
        });
        Page page = mailbox.list("inbox", " 王芳 ", 1, 1);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.unread()).isEqualTo(2);
        assertThat(page.drafts()).isEqualTo(3);
        assertThat(page.messages()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo("c");
            assertThat(row.seen()).isTrue();
            assertThat(row.from()).containsExactly(RECEIVER);
        });
    }

    @Test
    void readsHtmlAsTextAndMapsAttachmentsWithoutMarkingMailSeen() throws Exception {
        when(client.call(eq("Email/get"), anyMap())).thenReturn(JSON.readTree("""
                {"list":[{"id":"m","mailboxIds":{"i":true},"textBody":[{"partId":"0","type":"text/html"}],
                  "bodyValues":{"0":{"value":"<h2>周会</h2><p>甲 &amp; 乙<img src='track'></p>"}},
                  "attachments":[{"blobId":"blob","name":"计划.txt","type":"text/plain","size":9}]}]}
                """));
        Message detail = mailbox.read("m");
        assertThat(detail.body()).contains("周会", "甲 & 乙").doesNotContain("<", "track");
        assertThat(detail.attachments()).isEqualTo(EDIT.attachments());
        verify(client, never()).call(eq("Email/set"), anyMap());
    }

    @Test
    void rejectsMissingMessagesNonDraftsAndDraftsInMultipleFolders() throws Exception {
        for (String row : List.of("{}", """
                {"id":"old","mailboxIds":{"i":true},"keywords":{"$draft":true}}
                """, """
                {"id":"old","mailboxIds":{"d":true},"keywords":{"$seen":true}}
                """, """
                {"id":"old","mailboxIds":{"d":true,"s":true},"keywords":{"$draft":true}}
                """)) {
            when(client.call(eq("Email/get"), anyMap())).thenReturn(JSON.readTree("{\"list\":[" + row + "]}"));
            assertThatThrownBy(() -> mailbox.save(EDIT)).isInstanceOfSatisfying(MailException.class,
                    error -> assertThat(error.status()).isEqualTo(409));
            assertThatThrownBy(() -> mailbox.discard("old")).isInstanceOf(MailException.class);
        }
        verify(client, never()).call(eq("Email/set"), anyMap());
    }

    private JsonNode oldDraft() throws Exception {
        return JSON.readTree("""
                {"state":"before","list":[{"id":"old","mailboxIds":{"d":true},"keywords":{"$draft":true}}]}
                """);
    }

    @Test
    void failedReplacementRetainsTheOriginalDraft() throws Exception {
        when(client.call(eq("Email/get"), anyMap())).thenReturn(oldDraft());
        when(client.call(eq("Email/set"), anyMap())).thenAnswer(call -> {
            JsonNode args = JSON.valueToTree(call.getArgument(1, Map.class));
            assertThat(args.path("ifInState").asText()).isEqualTo("before");
            assertThat(args.has("destroy")).isFalse();
            assertThat(args.at("/create/draft/attachments/0/blobId").asText()).isEqualTo("blob");
            return JSON.readTree("{\"notCreated\":{\"draft\":{\"type\":\"overQuota\"}}}");
        });
        assertThatThrownBy(() -> mailbox.save(EDIT)).isInstanceOf(MailException.class);
        verify(client).call(eq("Email/set"), anyMap());
    }

    @Test
    void submissionUsesOnlyTheLoggedInIdentityThenRemovesThePreviousDraft() throws Exception {
        when(client.call(eq("Identity/get"), anyMap())).thenReturn(JSON.readTree("""
                {"list":[{"id":"other","email":"other@flowoa.test"},{"id":"mine","email":"zhangwei@flowoa.test"}]}
                """));
        when(client.call(eq("Email/get"), anyMap())).thenReturn(oldDraft(), JSON.readTree("""
                {"list":[{"id":"new","mailboxIds":{"s":true},"keywords":{"$seen":true}}]}
                """), oldDraft());
        when(client.call(eq("Email/set"), anyMap())).thenReturn(JSON.readTree("""
                {"created":{"draft":{"id":"new"}}}
                """), JSON.readTree("{\"destroyed\":[\"old\"]}"));
        when(client.call(eq("EmailSubmission/set"), anyMap())).thenAnswer(call -> {
            JsonNode args = JSON.valueToTree(call.getArgument(1, Map.class));
            assertThat(args.at("/create/send/identityId").asText()).isEqualTo("mine");
            assertThat(args.at("/create/send/emailId").asText()).isEqualTo("new");
            assertThat(args.at("/onSuccessUpdateEmail/#send/mailboxIds/s").asBoolean()).isTrue();
            return JSON.readTree("{\"created\":{\"send\":{\"id\":\"job\"}}}");
        });
        assertThat(mailbox.send(EDIT)).isEqualTo("new");
        verify(client).call("Email/set", Map.of("ifInState", "before", "destroy", List.of("old")));
    }
}
