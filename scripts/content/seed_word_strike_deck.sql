BEGIN;

ALTER TABLE content_revisions DISABLE TRIGGER published_revision_immutable;

DO $$
DECLARE
  v_actor_id UUID;
  v_deck_id CONSTANT UUID := 'a1b2c3d4-0000-4000-8000-000000000001';
  v_deck_rev_id CONSTANT UUID := 'a1b2c3d4-0000-4000-8000-000000000002';
  v_idx INT;
  v_word_id UUID;
  v_word_rev_id UUID;
  v_sense_id UUID;
  v_members JSONB := '[]'::jsonb;
  v_word_snapshot JSONB;
  v_rec RECORD;
BEGIN
  SELECT id INTO v_actor_id FROM users ORDER BY created_at LIMIT 1;
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'No user found in users table; register or seed a user first.';
  END IF;

  INSERT INTO content_items (id, content_type, created_by, published_revision_id, import_namespace, external_key)
  VALUES (v_deck_id, 'DECK', v_actor_id, v_deck_rev_id, 'word_strike_seed', 'deck_starter_45')
  ON CONFLICT (id) DO NOTHING;

  INSERT INTO content_revisions (
    id, content_item_id, version_no, schema_version, snapshot, status,
    change_summary, created_by, reviewed_by, reviewed_at, published_at
  )
  VALUES (
    v_deck_rev_id, v_deck_id, 1, 1,
    '{"title":"Word Strike Starter (45 từ)","level":"A2","members":[]}'::jsonb,
    'PUBLISHED', 'Seed starter deck for Word Strike', v_actor_id, v_actor_id, NOW(), NOW()
  )
  ON CONFLICT (id) DO NOTHING;

  INSERT INTO decks (id, published_revision_id, title, description, level)
  VALUES (
    v_deck_id,
    v_deck_rev_id,
    'Word Strike Starter (45 từ)',
    'Bộ từ vựng cơ bản 45 từ đa dạng độ dài và chữ cái đầu để luyện phản xạ Word Strike.',
    'A2'
  )
  ON CONFLICT (id) DO UPDATE SET
    title = EXCLUDED.title,
    description = EXCLUDED.description;

  v_idx := 0;
  FOR v_rec IN
    SELECT * FROM (VALUES
      ('sky', '/skaɪ/', 'NOUN', 'A1', 'bầu trời'),
      ('sun', '/sʌn/', 'NOUN', 'A1', 'mặt trời'),
      ('map', '/mæp/', 'NOUN', 'A1', 'bản đồ'),
      ('key', '/kiː/', 'NOUN', 'A1', 'chìa khóa'),
      ('cup', '/kʌp/', 'NOUN', 'A1', 'cái cốc'),
      ('box', '/bɒks/', 'NOUN', 'A1', 'cái hộp'),
      ('run', '/rʌn/', 'VERB', 'A1', 'chạy'),
      ('fly', '/flaɪ/', 'VERB', 'A1', 'bay'),
      ('jump', '/dʒʌmp/', 'VERB', 'A1', 'nhảy'),
      ('wind', '/wɪnd/', 'NOUN', 'A1', 'gió'),
      ('rain', '/reɪn/', 'NOUN', 'A1', 'cơn mưa'),
      ('star', '/stɑːr/', 'NOUN', 'A1', 'ngôi sao'),
      ('book', '/bʊk/', 'NOUN', 'A1', 'quyển sách'),
      ('time', '/taɪm/', 'NOUN', 'A1', 'thời gian'),
      ('plan', '/plæn/', 'NOUN', 'A2', 'kế hoạch'),
      ('code', '/kəʊd/', 'NOUN', 'A2', 'mã lệnh'),
      ('lamp', '/læmp/', 'NOUN', 'A1', 'đèn bàn'),
      ('desk', '/desk/', 'NOUN', 'A1', 'bàn làm việc'),
      ('note', '/nəʊt/', 'NOUN', 'A1', 'ghi chú'),
      ('path', '/pɑːθ/', 'NOUN', 'A2', 'con đường'),
      ('apple', '/ˈæp.əl/', 'NOUN', 'A1', 'quả táo'),
      ('river', '/ˈrɪv.ər/', 'NOUN', 'A1', 'dòng sông'),
      ('ocean', '/ˈəʊ.ʃən/', 'NOUN', 'A2', 'đại dương'),
      ('music', '/ˈmjuː.zɪk/', 'NOUN', 'A1', 'âm nhạc'),
      ('dream', '/driːm/', 'NOUN', 'A2', 'giấc mơ'),
      ('light', '/laɪt/', 'NOUN', 'A1', 'ánh sáng'),
      ('spark', '/spɑːrk/', 'NOUN', 'B1', 'tia lửa'),
      ('focus', '/ˈfəʊ.kəs/', 'VERB', 'B1', 'tập trung'),
      ('train', '/treɪn/', 'NOUN', 'A1', 'tàu hỏa'),
      ('cloud', '/klaʊd/', 'NOUN', 'A2', 'đám mây'),
      ('bridge', '/brɪdʒ/', 'NOUN', 'A2', 'cây cầu'),
      ('garden', '/ˈɡɑːr.dən/', 'NOUN', 'A1', 'khu vườn'),
      ('planet', '/ˈplæn.ɪt/', 'NOUN', 'A2', 'hành tinh'),
      ('rocket', '/ˈrɒk.ɪt/', 'NOUN', 'A2', 'tên lửa'),
      ('energy', '/ˈen.ə.dʒi/', 'NOUN', 'A2', 'năng lượng'),
      ('memory', '/ˈmem.ər.i/', 'NOUN', 'A2', 'trí nhớ'),
      ('shield', '/ʃiːld/', 'NOUN', 'B1', 'tấm khiên'),
      ('signal', '/ˈsɪɡ.nəl/', 'NOUN', 'B1', 'tín hiệu'),
      ('target', '/ˈtɑːr.ɡɪt/', 'NOUN', 'B1', 'mục tiêu'),
      ('victory', '/ˈvɪk.tər.i/', 'NOUN', 'B1', 'chiến thắng'),
      ('horizon', '/həˈraɪ.zən/', 'NOUN', 'B1', 'đường chân trời'),
      ('journey', '/ˈdʒɜːr.ni/', 'NOUN', 'A2', 'hành trình'),
      ('keyboard', '/ˈkiː.bɔːrd/', 'NOUN', 'A2', 'bàn phím'),
      ('velocity', '/vəˈlɒs.ə.ti/', 'NOUN', 'B1', 'vận tốc'),
      ('adventure', '/ədˈven.tʃər/', 'NOUN', 'A2', 'cuộc phiêu lưu')
    ) AS t(lemma, ipa, pos, cefr, meaning_vi)
  LOOP
    v_idx := v_idx + 1;
    v_word_id     := ('a1b2c3d4-0001-4000-8000-' || lpad(v_idx::text, 12, '0'))::uuid;
    v_word_rev_id := ('a1b2c3d4-0002-4000-8000-' || lpad(v_idx::text, 12, '0'))::uuid;
    v_sense_id    := ('a1b2c3d4-0003-4000-8000-' || lpad(v_idx::text, 12, '0'))::uuid;

    v_word_snapshot := jsonb_build_object(
      'lemma', v_rec.lemma,
      'ipa', v_rec.ipa,
      'senses', jsonb_build_array(
        jsonb_build_object(
          'id', v_sense_id::text,
          'part_of_speech', v_rec.pos,
          'cefr_level', v_rec.cefr,
          'meaning_vi', v_rec.meaning_vi,
          'examples', '[]'::jsonb
        )
      )
    );

    INSERT INTO content_items (id, content_type, created_by, published_revision_id, import_namespace, external_key)
    VALUES (v_word_id, 'WORD', v_actor_id, v_word_rev_id, 'word_strike_seed', 'word_' || v_rec.lemma)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO content_revisions (
      id, content_item_id, version_no, schema_version, snapshot, status,
      change_summary, created_by, reviewed_by, reviewed_at, published_at
    )
    VALUES (
      v_word_rev_id, v_word_id, 1, 1,
      v_word_snapshot,
      'PUBLISHED', 'Seed word for Word Strike', v_actor_id, v_actor_id, NOW(), NOW()
    )
    ON CONFLICT (id) DO UPDATE SET snapshot = EXCLUDED.snapshot;

    INSERT INTO words (id, published_revision_id, lemma, language_code, ipa)
    VALUES (v_word_id, v_word_rev_id, v_rec.lemma, 'en', v_rec.ipa)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO word_senses (id, word_id, word_revision_id, sense_no, part_of_speech, cefr_level, meaning_vi)
    VALUES (v_sense_id, v_word_id, v_word_rev_id, 1, v_rec.pos, v_rec.cefr, v_rec.meaning_vi)
    ON CONFLICT (id) DO UPDATE SET meaning_vi = EXCLUDED.meaning_vi;

    INSERT INTO deck_words (deck_id, word_sense_id, position)
    VALUES (v_deck_id, v_sense_id, v_idx)
    ON CONFLICT (deck_id, word_sense_id) DO NOTHING;

    v_members := v_members || jsonb_build_array(
      jsonb_build_object(
        'position', v_idx,
        'word_sense_id', v_sense_id::text,
        'word_id', v_word_id::text,
        'pinned_word_revision_id', v_word_rev_id::text
      )
    );
  END LOOP;

  UPDATE content_revisions
  SET snapshot = jsonb_build_object(
    'title', 'Word Strike Starter (45 từ)',
    'level', 'A2',
    'members', v_members
  )
  WHERE id = v_deck_rev_id;
END $$;

ALTER TABLE content_revisions ENABLE TRIGGER published_revision_immutable;

COMMIT;
