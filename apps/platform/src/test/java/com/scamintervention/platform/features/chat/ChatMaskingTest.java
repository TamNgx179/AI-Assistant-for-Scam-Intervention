package com.scamintervention.platform.features.chat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** P18 EC-8: what may reach the AI from chat text. */
class ChatMaskingTest {

    @Test
    void accountCardAndPhoneNumbersAreRemovedEvenWhenSplit() {
        assertThat(ChatMasking.mask("STK 1234567890 nhé")).isEqualTo("STK [SO] nhé");
        assertThat(ChatMasking.mask("số 1234 5678 90")).isEqualTo("số [SO]");
        assertThat(ChatMasking.mask("thẻ 4111-1111-1111-1111")).isEqualTo("thẻ [SO]");
        assertThat(ChatMasking.mask("gọi 0909.123.456")).isEqualTo("gọi [SO]");
    }

    @Test
    void shortNumbersAndAmountsStay() {
        assertThat(ChatMasking.mask("chuyển 500000 đồng lúc 9 giờ")).isEqualTo("chuyển 500000 đồng lúc 9 giờ");
        assertThat(ChatMasking.mask("mã 12345678")).isEqualTo("mã 12345678");
    }

    @Test
    void emailsAreRemovedAndLinksKeepOnlyTheirHost() {
        assertThat(ChatMasking.mask("mail lan.anh+1@example.com.vn nha")).isEqualTo("mail [EMAIL] nha");
        assertThat(ChatMasking.mask("vào https://Bank-Verify.example/login?id=99"))
                .isEqualTo("vào [LINK bank-verify.example]");
        assertThat(ChatMasking.mask("hoặc www.evil.test/x")).isEqualTo("hoặc [LINK www.evil.test]");
    }

    @Test
    void ordinaryTextIsUnchanged() {
        assertThat(ChatMasking.mask("Tối nay ăn gì? Ok.")).isEqualTo("Tối nay ăn gì? Ok.");
        assertThat(ChatMasking.mask(null)).isEmpty();
    }
}
