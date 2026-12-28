from worker.database import DatabaseClient
from worker.extractor import ExtractedMetadata


def test_idempotent_duplicate_detection():
    db = DatabaseClient(force_mock=True)
    college_id = "col-alpha-1"
    source_id = "src-001"
    canonical_url = "https://college.edu/notices/1"
    content_hash = "abc123hash999"

    meta = ExtractedMetadata(
        category="examination",
        dates_extracted=["15/11/2026"],
        deadlines_extracted=[],
        eligibility_criteria=[],
        required_documents=[],
        action_items=[],
        supporting_passages={},
        confidence_score=0.85
    )

    # First save -> Inserted new
    res1 = db.save_notice(
        college_id=college_id,
        source_id=source_id,
        canonical_url=canonical_url,
        original_url=canonical_url,
        title="Exam Notice",
        raw_content="Exam notice body",
        normalized_content="exam notice body",
        content_hash=content_hash,
        document_type="HTML",
        extraction=meta
    )
    assert res1["status"] == "INSERTED_NEW"

    # Second save with exact same hash -> Skipped duplicate
    res2 = db.save_notice(
        college_id=college_id,
        source_id=source_id,
        canonical_url=canonical_url,
        original_url=canonical_url,
        title="Exam Notice",
        raw_content="Exam notice body",
        normalized_content="exam notice body",
        content_hash=content_hash,
        document_type="HTML",
        extraction=meta
    )
    assert res2["status"] == "SKIPPED_DUPLICATE"
    assert res2["notice_id"] == res1["notice_id"]


def test_outdated_filter_does_not_drop_body_cohort_year():
    db = DatabaseClient(force_mock=True)
    meta = ExtractedMetadata(
        category="placement",
        dates_extracted=["15/11/2026"],
        deadlines_extracted=[],
        eligibility_criteria=[],
        required_documents=[],
        action_items=[],
        supporting_passages={},
        confidence_score=0.9
    )

    res = db.save_notice(
        college_id="col-alpha-1",
        source_id="src-001",
        canonical_url="https://college.edu/notices/2",
        original_url="https://college.edu/notices/2",
        title="Campus Drive Notice",
        raw_content="Students from 2024 batch onward are eligible for the drive.",
        normalized_content="students from 2024 batch onward are eligible",
        content_hash="cohort-hash-001",
        document_type="HTML",
        extraction=meta
    )
    assert res["status"] == "INSERTED_NEW"

    old_res = db.save_notice(
        college_id="col-alpha-1",
        source_id="src-001",
        canonical_url="https://college.edu/notices/old",
        original_url="https://college.edu/notices/old",
        title="Exam Schedule 2022",
        raw_content="Old notice from 2022.",
        normalized_content="old notice from 2022",
        content_hash="old-hash-001",
        document_type="HTML",
        extraction=meta
    )
    assert old_res["status"] == "SKIPPED_OUTDATED"


def test_notifier_chunks_tokens_and_omits_flutter_click_action(monkeypatch):
    import sys
    import types
    from worker import notifier

    sent_batches = []
    captured_android_kwargs = []

    class FakeAndroidNotification:
        def __init__(self, **kwargs):
            captured_android_kwargs.append(kwargs)

    class FakeAndroidConfig:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

    class FakeNotification:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

    class FakeMulticastMessage:
        def __init__(self, tokens, **kwargs):
            self.tokens = tokens
            self.kwargs = kwargs

    class FakeResponse:
        def __init__(self, count):
            self.success_count = count
            self.failure_count = 0

    fake_messaging = types.SimpleNamespace(
        AndroidNotification=FakeAndroidNotification,
        AndroidConfig=FakeAndroidConfig,
        Notification=FakeNotification,
        MulticastMessage=FakeMulticastMessage,
        send_each_for_multicast=lambda msg: (sent_batches.append(len(msg.tokens)), FakeResponse(len(msg.tokens)))[1]
    )
    fake_firebase = types.SimpleNamespace(messaging=fake_messaging)

    monkeypatch.setattr(notifier, "init_firebase_admin", lambda: True)
    monkeypatch.setitem(sys.modules, "firebase_admin", fake_firebase)
    monkeypatch.setitem(sys.modules, "firebase_admin.messaging", fake_messaging)

    tokens = [f"tok-{i}" for i in range(1205)]
    res = notifier.send_notice_push_notification(
        device_tokens=tokens,
        notice_id="n-123",
        title="Test Notice",
        body="Body",
        category="examination",
        is_high_priority=True
    )

    assert sent_batches == [500, 500, 205]
    assert res["success_count"] == 1205
    assert res["failure_count"] == 0
    assert "click_action" not in captured_android_kwargs[0]


def test_parse_rss_published_at_to_iso_utc():
    from worker.main import _parse_published_at

    assert _parse_published_at("Sat, 26 Dec 2026 06:08:06 +0000") == "2026-12-26T06:08:06+00:00"
    assert _parse_published_at("2026-12-23T07:55:15Z") == "2026-12-23T07:55:15+00:00"
    assert _parse_published_at("") is None
    assert _parse_published_at(None) is None


def test_worker_fails_fast_in_github_actions_without_secrets(monkeypatch):
    import asyncio
    from worker import main as worker_main

    monkeypatch.setenv("GITHUB_ACTIONS", "true")
    monkeypatch.setattr(worker_main.settings, "supabase_url", "https://your-project-ref.supabase.co")
    monkeypatch.setattr(worker_main.settings, "supabase_service_role_key", "")
    monkeypatch.setattr(worker_main.settings, "firebase_service_account_json", "")
    monkeypatch.setattr(worker_main.settings, "firebase_credentials_json_path", "nonexistent.json")

    assert asyncio.run(worker_main.run_worker()) == 1
