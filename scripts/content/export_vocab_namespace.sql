-- Xuất danh sách từ vựng đang xuất bản của một import_namespace (mặc định: vi_en_500_v1)
-- Chỉ đọc dữ liệu nội dung; KHÔNG xuất user, token hay bí mật.
-- Trong pgAdmin: chạy Query và lưu kết quả cột `export_json` thành file `vi_en_500_export.json`.
-- Trong psql:
--   psql -X -U postgres -d masterenglish -At -f export_vocab_namespace.sql > vi_en_500_export.json

SELECT jsonb_pretty(
    jsonb_build_object(
        'namespace', 'vi_en_500_v1',
        'exportedAt', CURRENT_TIMESTAMP,
        'totalWords', COUNT(*),
        'entries', COALESCE(
            jsonb_agg(
                jsonb_build_object(
                    'externalKey', ci.external_key,
                    'lemma', COALESCE(cr.snapshot -> 'data' ->> 'lemma', cr.snapshot ->> 'lemma'),
                    'ipa', COALESCE(cr.snapshot -> 'data' ->> 'ipa', cr.snapshot ->> 'ipa'),
                    'senses', COALESCE(
                        (
                            SELECT jsonb_agg(
                                jsonb_build_object(
                                    'senseNo', (s ->> 'sense_no')::int,
                                    'partOfSpeech', s ->> 'part_of_speech',
                                    'cefrLevel', s ->> 'cefr_level',
                                    'meaningVi', s ->> 'meaning_vi',
                                    'definitionEn', s ->> 'definition_en'
                                )
                                ORDER BY COALESCE((s ->> 'sense_no')::int, 0)
                            )
                            FROM jsonb_array_elements(
                                COALESCE(cr.snapshot -> 'data', cr.snapshot) -> 'senses'
                            ) AS s
                        ),
                        '[]'::jsonb
                    )
                )
                ORDER BY ci.external_key
            ),
            '[]'::jsonb
        )
    )
) AS export_json
FROM content_items ci
JOIN content_revisions cr ON cr.id = ci.published_revision_id
WHERE ci.content_type = 'WORD'
  AND ci.import_namespace = 'vi_en_500_v1'
  AND ci.is_archived = FALSE
  AND ci.access_revoked_at IS NULL
  AND cr.status = 'PUBLISHED';
