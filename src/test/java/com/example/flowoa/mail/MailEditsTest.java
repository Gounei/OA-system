package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import com.example.flowoa.mail.MailEdits.Input;
import com.example.flowoa.mail.MailEdits.Receipt;
import com.example.flowoa.mail.MailModels.Address;
import com.example.flowoa.mail.MailModels.Attachment;
import com.example.flowoa.mail.MailModels.Contact;
import com.example.flowoa.mail.MailModels.Letter;
import com.example.flowoa.mail.MailModels.Message;
import org.junit.jupiter.api.Test;

class MailEditsTest {
    private static final String SENDER = "zhangwei@flowoa.test";
    private static final String TO = "wangfang@flowoa.test";
    private static final String CC = "manager@flowoa.test";
    private static final List<Contact> DIRECTORY = List.of(
            new Contact(11, "王芳", TO, "产品部", "产品经理"),
            new Contact(5, "周启航", CC, "技术部", "部门经理"));
    private static final List<Address> RECIPIENTS = List.of(new Address("王芳", TO));
    private final MailEdits edits = new MailEdits();
    private final JmapMailbox mailbox = mock(JmapMailbox.class);

    @Test
    void usesDirectoryNamesDeduplicatesToAndCcAndSendsOncePerRequest() {
        var input = new Input("request-1", null, List.of(" WangFang@flowoa.test ", TO),
                List.of(TO, CC, CC), "评审", "明天见", List.of());
        var expected = new Letter(null, RECIPIENTS, List.of(new Address("周启航", CC)), "评审", "明天见", List.of());
        when(mailbox.send(expected)).thenReturn("sent-1");
        var receipt = edits.write(SENDER, mailbox, DIRECTORY, input, true);
        assertThat(receipt).isEqualTo(new Receipt("sent-1", List.of()));
        assertThat(edits.write(SENDER, mailbox, DIRECTORY, input, true)).isEqualTo(receipt);
        verify(mailbox).send(expected);
        verifyNoMoreInteractions(mailbox);
    }

    @Test
    void rejectsMissingInvalidOrExternalRecipientsBeforeDelivery() {
        for (var recipients : List.of(List.<String>of(), List.of("  "), List.of("bad-address"),
                List.of("unknown@flowoa.test"), List.of("person@outside.invalid"))) {
            assertRejected(new Input("request-2", null, recipients, List.of(CC), "通知", "", null));
        }
        assertRejected(new Input("request-2", null, List.of(TO), List.of("x@outside.invalid"), "通知", "", null));
        verifyNoInteractions(mailbox);
    }

    @Test
    void savesIncompleteDraftButRechecksRecipientsAndContentOnSend() {
        var incomplete = new Input("request-3", null, null, null, null, "稍后补充", null);
        when(mailbox.save(any())).thenReturn("draft-1");
        assertThat(edits.write(SENDER, mailbox, DIRECTORY, incomplete, false).id()).isEqualTo("draft-1");
        assertRejected(incomplete);
        assertRejected(new Input("request-4", "draft-1", List.of(TO), null, "", "  ", null));
        // 王芳已停用，被移出最新通讯录。不能根据之前保存的草稿收件人继续投递。
        var send = new Input("request-5", "draft-1", List.of(TO), null, "通知", "正文", null);
        assertThatThrownBy(() -> edits.write(SENDER, mailbox, List.of(DIRECTORY.get(1)), send, true))
                .isInstanceOfSatisfying(MailException.class, e -> assertThat(e.status()).isEqualTo(400));
        verify(mailbox, never()).send(any());
    }

    @Test
    void rejectsForgedOrAnotherAccountsUploadedBlob() {
        edits.uploaded(CC, file("other-account"));
        for (String blob : List.of("forged", "other-account")) {
            assertRejected(new Input("request-6", null, List.of(TO), null, "附件", "", List.of(blob)));
        }
        verifyNoInteractions(mailbox);
    }

    @Test
    void usesReplacementDraftAndReencodedAttachmentsForNextEdit() {
        var retained = file("retained");
        var added = file("uploaded");
        edits.uploaded(SENDER, added);
        when(mailbox.read("old")).thenReturn(message("old", "drafts", List.of(retained, file("removed"))));
        var draft = new Input("request-7", "old", List.of(TO), null, "预算", "", List.of("retained", "uploaded"));
        var saved = new Letter("old", RECIPIENTS, List.of(), "预算", "", List.of(retained, added));
        when(mailbox.save(saved)).thenReturn("new");
        var reencoded = List.of(file("stored-1"), file("stored-2"));
        when(mailbox.read("new")).thenReturn(message("new", "drafts", reencoded));
        var receipt = edits.write(SENDER, mailbox, DIRECTORY, draft, false);
        assertThat(receipt).isEqualTo(new Receipt("new", reencoded));
        var send = new Input("request-8", receipt.id(), List.of(TO), null, "预算", "已核对",
                receipt.attachments().stream().map(Attachment::blobId).toList());
        edits.write(SENDER, mailbox, DIRECTORY, send, true);
        verify(mailbox).send(new Letter("new", RECIPIENTS, List.of(), "预算", "已核对", reencoded));
    }

    @Test
    void rejectsAttachmentsFromANonDraftMessage() {
        when(mailbox.read("already-sent")).thenReturn(message("already-sent", "sent", List.of(file("retained"))));
        var input = new Input("request-9", "already-sent", List.of(TO), null, "通知", "", List.of("retained"));
        assertThatThrownBy(() -> edits.write(SENDER, mailbox, DIRECTORY, input, false))
                .isInstanceOfSatisfying(MailException.class, e -> assertThat(e.status()).isEqualTo(409));
        verify(mailbox, never()).save(any());
    }

    private void assertRejected(Input input) {
        assertThatThrownBy(() -> edits.write(SENDER, mailbox, DIRECTORY, input, true))
                .isInstanceOfSatisfying(MailException.class, e -> assertThat(e.status()).isEqualTo(400));
    }

    private static Attachment file(String id) {
        return new Attachment(id, id + ".txt", "text/plain", 12);
    }

    private static Message message(String id, String folder, List<Attachment> files) {
        return new Message(id, folder, List.of(), RECIPIENTS, List.of(), "预算", "", "", true, true, "", files);
    }
}
