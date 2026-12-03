from types import SimpleNamespace

from ai_service.fusion import HIGH, LOW, MEDIUM, LineSignals, fuse


def ev(type_, at_ms):
    return SimpleNamespace(type=type_, at_ms=at_ms)


# ---- ScoreSession

def test_quiet_session_is_low(rules_only):
    v = rules_only.score_session([ev("screen_view", 0), ev("amount_edit", 3000)], False, 1.0)
    assert v.level == LOW and not v.interrupt and v.question is None


def test_call_paste_new_payee_is_high_and_asks_a_question(rules_only):
    events = [ev("screen_view", 0), ev("call_active", 500), ev("field_paste", 4000), ev("app_background", 6000)]
    v = rules_only.score_session(events, True, 1.0)
    assert v.level == HIGH and v.interrupt and v.question
    assert {"call_active", "field_paste"} <= set(v.signals)


def test_call_and_paste_without_new_payee_is_not_high_on_its_own(rules_only):
    v = rules_only.score_session([ev("call_active", 100), ev("field_paste", 4000)], False, 1.0)
    assert v.level in (LOW, MEDIUM) and not v.interrupt


def test_background_then_quick_confirm_is_flagged(rules_only):
    v = rules_only.score_session([ev("app_background", 1000), ev("app_foreground", 9000), ev("confirm_tap", 12000)], True, 5.0)
    assert "background_then_confirm" in v.signals


# ---- Assess

def assess(detector, **overrides):
    args = dict(note="", is_new_payee=False, amount_vs_baseline=1.0, time_to_confirm_ms=20000,
                account_pasted=False, background_count=0, confirm_tap_count=1)
    return detector.assess(**{**args, **overrides})


def test_assess_ordinary_transfer_is_low(rules_only):
    v = assess(rules_only, note="tien com thang 10")
    assert v.level == LOW and not v.interrupt


def test_assess_note_with_scam_phrase_raises_risk(rules_only):
    v = assess(rules_only, note="nop phi nhan thuong trung thuong iPhone", is_new_payee=True)
    assert v.level in (MEDIUM, HIGH) and "PRIZE" in v.reasons


def test_assess_interrupt_always_has_a_question(rules_only):
    v = assess(rules_only, note="chuyen vao tai khoan an toan de xac minh", is_new_payee=True, account_pasted=True)
    assert v.level == HIGH and v.interrupt and v.question


# ---- AnalyzeConversation

def test_chat_with_otp_and_impersonation_is_high(rules_only):
    lines = [("Tôi là nhân viên ngân hàng, tài khoản anh liên quan vụ án.", 0), ("Anh đọc mã OTP cho tôi ngay.", 4000)]
    assert rules_only.analyze_conversation(lines).level == HIGH


def test_chat_with_bank_otp_warning_is_low(rules_only):
    v = rules_only.analyze_conversation([("Mã OTP của quý khách là 482913. Không chia sẻ mã này cho bất kỳ ai.", 0)])
    assert v.level == LOW


def test_empty_chat_is_low(rules_only):
    assert rules_only.analyze_conversation([]).level == LOW


def test_chat_window_is_capped(rules_only):
    lines = [(f"tin {i}", i) for i in range(100)]
    assert rules_only.analyze_conversation(lines).level == LOW


# ---- fusion

def test_missing_layers_are_neutral():
    assert fuse([LineSignals()]).level == LOW


def test_fast_model_cannot_cancel_a_rule_hit():
    rule_only = fuse([LineSignals(hits={"OTP_REQUEST": "action"})])
    with_benign_l2 = fuse([LineSignals(hits={"OTP_REQUEST": "action"}, p_fast=0.001)])
    assert with_benign_l2.level != LOW and with_benign_l2.probability > 0.3 * rule_only.probability

