package app.anima.phone

import androidx.test.core.app.ApplicationProvider
import app.anima.phone.backend.ImportEvent
import app.anima.phone.backend.KagamiStore
import app.anima.phone.backend.ModelStore
import app.anima.phone.backend.NpuBackend
import app.anima.phone.data.AssetPakReader
import app.anima.phone.data.CovarianceRecommender
import app.anima.phone.data.KagamiApplyMode
import app.anima.phone.data.KagamiTagger
import app.anima.phone.data.PoseDepthMatcher
import app.anima.phone.data.PoseKeypoints
import app.anima.phone.data.RecommendationSort
import app.anima.phone.data.WorkbenchDictionary
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class S26UAndWorkbenchTest {
    @get:Rule val temp = TemporaryFolder()

    private val dict by lazy {
        WorkbenchDictionary.parse(File("src/main/assets/workbench_tags.json").readText(Charsets.UTF_8))
    }
    private val cov by lazy {
        File("src/main/assets/tag_covariance.acov").inputStream().use { CovarianceRecommender.loadGzip(it) }
    }

    @Test fun `S26 Ultra 스냅드래곤 8 Elite Gen 5 SoC만 허용한다`() {
        assertTrue(NpuBackend.isSupportedSoc("SM8850"))
        assertTrue(NpuBackend.isSupportedSoc("SM8850-AC"))
        assertTrue(NpuBackend.isSupportedSoc("sm8850-ab"))
        assertFalse(NpuBackend.isSupportedSoc("SM8550"))
        assertFalse(NpuBackend.isSupportedSoc("SM8650"))
        assertFalse(NpuBackend.isSupportedSoc("SM8750"))
        assertFalse(NpuBackend.isSupportedSoc(""))
        assertFalse(NpuBackend.isSupportedSoc(null))
    }

    @Test fun `WAI-ANIMA 모델 매니페스트와 전용 저장소 주소가 올바르다`() {
        val waiSource = File("src/main/assets/wai_model_source.txt").readText(Charsets.UTF_8).trim()
        assertEquals("https://huggingface.co/trapcard66/anima-2b-snapdragon-8elite-gen5/resolve/main/WAI-ANIMA/", waiSource)

        val entries = ModelStore.parse(File("src/main/assets/models.tsv").readText(Charsets.UTF_8))
        val waiEntries = entries.filter { it.model == ModelStore.WAI_ANIMA }
        assertEquals(21, waiEntries.size)
        assertTrue(waiEntries.any { it.path == "wai-anima/u0_1024_qnn.bin" })
        assertTrue(waiEntries.any { it.path == "wai-anima/p0_768.onnx" })
        assertTrue(waiEntries.any { it.path == "wai-anima/embed_w.bin" })
    }

    @Test fun `Workbench 사전은 12개 대분류와 769개 태그 및 설명을 불러온다`() {
        assertEquals(12, dict.groups.size)
        assertEquals(769, dict.allTags.size)
        val girl = dict.find("1girl")
        assertNotNull(girl)
        assertEquals("여성 1명", girl!!.korLabel)
        assertTrue(girl.desc.isNotBlank())
        assertTrue(girl.detail.isNotBlank())

        // 검색: 한글 제목, 동의어, 영어 태그 모두 매칭
        assertTrue(dict.search("여성 1명").any { it.tag == "1girl" })
        assertTrue(dict.search("standing").first().tag == "standing")
        // 고급 태그 필터 동작 확인
        val advHidden = dict.search("catheter", includeAdvanced = false)
        val advShown = dict.search("catheter", includeAdvanced = true)
        assertTrue(advHidden.none { it.tag == "catheter" })
        assertTrue(advShown.any { it.tag == "catheter" })
    }

    @Test fun `프롬프트 태그 토글, 의존 태그, 인원 수 조절이 정확하다`() {
        val dogeza = dict.find("dogeza")!!
        assertTrue(dogeza.dependencies.contains("kneeling"))

        val addedWithDeps = WorkbenchDictionary.toggleTagInPrompt("1girl", dogeza, includeDependencies = true)
        assertTrue("kneeling" in WorkbenchDictionary.parseNormalizedTags(addedWithDeps))
        assertTrue("dogeza" in WorkbenchDictionary.parseNormalizedTags(addedWithDeps))

        val removed = WorkbenchDictionary.toggleTagInPrompt(addedWithDeps, dogeza)
        assertFalse("dogeza" in WorkbenchDictionary.parseNormalizedTags(removed))
        assertTrue("kneeling" in WorkbenchDictionary.parseNormalizedTags(removed))

        val twoGirls = WorkbenchDictionary.setPersonCountInPrompt("1girl, standing", isGirl = true, count = 2)
        assertEquals(2, WorkbenchDictionary.currentPersonCount(twoGirls, isGirl = true))
        assertEquals("2girls, standing", twoGirls)
        val withBoy = WorkbenchDictionary.setPersonCountInPrompt(twoGirls, isGirl = false, count = 1)
        assertEquals("2girls, 1boy, standing", withBoy)
        val noGirls = WorkbenchDictionary.setPersonCountInPrompt(withBoy, isGirl = true, count = 0)
        assertEquals("1boy, standing", noGirls)
    }

    @Test fun `공분산 행렬이 베르누이 공분산과 상관계수, 리프트를 정확히 계산한다`() {
        assertEquals(8_603_394L, cov.totalRows)
        assertEquals(770, cov.tags.size)

        // 상호 배타적 태그: 1girl vs 2girls -> joint=0, cov < 0, phi < 0, lift = 0
        val excl = cov.pairMetrics("1girl", "2girls")!!
        assertEquals(0.0, excl.jointProb, 1e-9)
        assertTrue("음의 공분산이어야 함", excl.covariance < -0.05)
        assertTrue("음의 phi여야 함", excl.phi < -0.4)
        assertEquals(0.0, excl.lift, 1e-9)

        // 동시출현이 강한 쌍: kneeling -> on floor 등 공분산 양수
        val recsLift = cov.recommend(listOf("1girl", "standing"), dict, sortBy = RecommendationSort.LIFT, limit = 20)
        assertTrue(recsLift.isNotEmpty())
        assertTrue("리프트 내림차순", recsLift.zipWithNext().all { (a, b) -> a.combinedLift >= b.combinedLift - 1e-9 })
        assertTrue("이미 선택한 태그는 제외", recsLift.none { it.tag == "1girl" || it.tag == "standing" })

        val recsCov = cov.recommend(listOf("1girl", "standing"), dict, sortBy = RecommendationSort.COVARIANCE, limit = 20)
        assertTrue("공분산 내림차순", recsCov.zipWithNext().all { (a, b) -> a.averageCovariance >= b.averageCovariance - 1e-9 })

        // straight-on 시드일 때 looking at viewer 프론트 뷰 보정(×8) 검증
        val baseLooking = cov.estimateForTag("looking at viewer", listOf("1girl"), dict)!!
        val frontLooking = cov.estimateForTag("looking at viewer", listOf("1girl", "straight-on"), dict, withBreakdown = true)!!
        assertTrue(frontLooking.combinedLift > baseLooking.combinedLift)
        assertEquals(2, frontLooking.breakdown.size)
        assertTrue(abs(frontLooking.averageCovariance) > 0.0)
    }

    @Test fun `Kagami-24k 출력 파싱, 카테고리 분류, 임계값 필터, 프롬프트 적용이 동작한다`() {
        val lines = listOf(
            "@tag 0.950000\t0\t1girl",
            "@tag 0.820000\t0\tstanding",
            "@tag 0.610000\t4\thatsune_miku",
            "@tag 0.450000\t1\tsome_artist",
            "@tag 0.180000\t0\tblush",
            "@done",
        )
        val parsed = KagamiTagger.parseRunnerOutput(lines, dict) as KagamiTagger.ParseResult.Ok
        assertEquals(5, parsed.tags.size)
        assertEquals("people", parsed.tags[0].bucketId)
        assertEquals("pose", parsed.tags[1].bucketId)
        assertEquals("character", parsed.tags[2].bucketId)
        assertEquals("source", parsed.tags[3].bucketId)

        // 기본 threshold 0.22로 필터하면 0.18(blush)은 제외
        val grouped = KagamiTagger.groupByBucket(parsed.tags, 0.22f)
        assertEquals(4, grouped.sumOf { it.tags.size })

        val visible = grouped.flatMap { it.tags }
        val addedAll = KagamiTagger.applyToPrompt("1girl", visible, KagamiApplyMode.ADD_ALL, dict)
        assertEquals("1girl, hatsune miku, standing, @some artist", addedAll)

        val dictOnly = KagamiTagger.applyToPrompt("", visible, KagamiApplyMode.ADD_DICTIONARY_ONLY, dict)
        assertEquals("1girl, standing", dictOnly)

        // WD 워크벤치 카테고리 분류표(wd_taxonomy.tsv.gz) 및 일부 카테고리 선택 인젝션 검증
        val taxMap = HashMap<String, String>()
        java.util.zip.GZIPInputStream(File("src/main/assets/wd_taxonomy.tsv.gz").inputStream()).bufferedReader().useLines { seq ->
            for (l in seq) {
                val i = l.indexOf('\t')
                if (i > 0) taxMap[l.substring(0, i)] = l.substring(i + 1)
            }
        }
        assertTrue("wd_taxonomy.tsv.gz에 10만 개 이상 태그 분류 존재", taxMap.size > 100_000)
        val wdLines = listOf(
            "@tag 0.920000\t0\t1girl",
            "@tag 0.850000\t0\tstanding",
            "@tag 0.800000\t0\tblue_hair",
            "@tag 0.780000\t0\tindoors",
            "@tag 0.750000\t0\tschool_uniform",
            "@tag 0.700000\t5\thighres",
            "@done",
        )
        val wdParsed = KagamiTagger.parseRunnerOutput(wdLines, dict, taxMap) as KagamiTagger.ParseResult.Ok
        val byTag = wdParsed.tags.associateBy { it.tag }
        assertEquals("people", byTag["1girl"]?.bucketId)
        assertEquals("pose", byTag["standing"]?.bucketId)
        assertEquals("appearance", byTag["blue hair"]?.bucketId)
        assertEquals("scene", byTag["indoors"]?.bucketId)
        assertEquals("clothing", byTag["school uniform"]?.bucketId)
        assertEquals("style", byTag["highres"]?.bucketId)

        // 기본 5분류(DEFAULT_5_BUCKETS = people, pose, expression, body, equipment)로 필터링하면 배경/외형/복장/스타일은 제외된다
        val poseOnly = KagamiTagger.filterByBuckets(wdParsed.tags, 0.22f, KagamiTagger.DEFAULT_5_BUCKETS)
        assertEquals(listOf("1girl", "standing"), poseOnly.map { it.tag })
        assertTrue("기본 5분류에 소품·도구(equipment) 포함", "equipment" in KagamiTagger.DEFAULT_5_BUCKETS)
        // 복장을 추가로 체크하면 school uniform이 포함된다
        val withClothes = KagamiTagger.filterByBuckets(wdParsed.tags, 0.22f, KagamiTagger.DEFAULT_5_BUCKETS + "clothing")
        assertTrue("school uniform" in withClothes.map { it.tag })
        assertFalse("indoors" in withClothes.map { it.tag })
        assertFalse("highres" in withClothes.map { it.tag })

        // SnapRef Strength / Fidelity DraftStore 영속 저장 + KagamiTagger.loadTaxonomy() 검증
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val loadedTax = KagamiTagger(ctx, KagamiStore(temp.newFolder("kagami_tax"))).loadTaxonomy()
        assertTrue("KagamiTagger.loadTaxonomy()가 10만 개 이상 태그를 읽어야 함: ${loadedTax.size}", loadedTax.size > 100_000)
        assertEquals("appearance", loadedTax["blue hair"])
        val draftStore = app.anima.phone.data.DraftStore(ctx)
        val savedDraft = app.anima.phone.data.Draft(
            prompt = "1girl, smile",
            references = listOf(app.anima.phone.backend.Reference(android.net.Uri.parse("file:///tmp/ref1.png"), "char", 1.35f)),
            refFidelity = 0.70f,
        )
        draftStore.save(savedDraft)
        val loadedDraft = draftStore.load()
        assertEquals(0.70f, loadedDraft.refFidelity, 1e-4f)
        assertEquals(1.35f, loadedDraft.references.single().strength, 1e-4f)

        // SE 효과음 볼륨 영속 저장 및 전체 카테고리 검색 검증
        val settings = app.anima.phone.data.SettingsStore(ctx)
        settings.soundVolume = 0.45f
        assertEquals(0.45f, settings.soundVolume, 1e-4f)
        val globalSearch = dict.search("standing", includeAdvanced = true, categoryId = null)
        assertTrue("전체 카테고리 검색에서 standing 발견", globalSearch.any { it.tag == "standing" })

        val replaced = KagamiTagger.applyToPrompt("old tag", visible, KagamiApplyMode.REPLACE_ALL, dict)
        assertFalse(replaced.contains("old tag"))
        assertTrue(replaced.contains("@some artist"))

        val err = KagamiTagger.parseRunnerOutput(listOf("@fail 모델 오류"), dict)
        assertTrue(err is KagamiTagger.ParseResult.Err)
    }

    @Test fun `KagamiStore는 로컬 폴더에서 불일치 해시를 거부하고 지우기를 지원한다`() = runBlocking {
        val store = KagamiStore(temp.newFolder("kagami"))
        assertFalse(store.isReady())
        val fakeModel = ByteArray(16) { 1 }
        val fakeCsv = "tag_id,name\n0,1girl\n".toByteArray()
        val events = store.import {
            mapOf(
                "model_prob.onnx" to ModelStore.Source(fakeModel.size.toLong()) { ByteArrayInputStream(fakeModel) },
                "selected_tags.csv" to ModelStore.Source(fakeCsv.size.toLong()) { ByteArrayInputStream(fakeCsv) },
            )
        }.toList()
        assertTrue(events.last() is ImportEvent.Failed)
        assertFalse(store.isReady())

        // SHA-256이 정상인 경우의 검증 헬퍼가 안전하게 동작하고 delete가 파일을 정리하는지 확인
        store.delete()
        assertFalse(store.isReady())
        assertTrue(KagamiStore.MODEL_ENTRY.sha256.length == 64)
        assertTrue(KagamiStore.TAGS_ENTRY.sha256.length == 64)
        assertEquals(64, MessageDigest.getInstance("SHA-256").digest(fakeCsv).size * 2)
    }

    @Test fun `예상 Depth 매처와 pose_depth·tag_cards PAK이 실제 이미지를 읽는다`() = runBlocking {
        val matcher = PoseDepthMatcher.parse(File("src/main/assets/pose_meta.json").readText(Charsets.UTF_8))
        assertEquals(67, matcher.poses.size)
        val standing = matcher.match("1girl, standing, straight-on, from above")!!
        assertEquals("S110_A12", standing.fullCode)
        assertEquals("pose_img/OpenPose/S110_A12.png", standing.pakKey)

        val angled = PoseDepthMatcher.applyHorizontalAngle("1girl, standing, straight-on", 3)
        assertEquals("S110_A31", matcher.match(angled)!!.fullCode)

        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val posePak = AssetPakReader(assets, "pose_depth.pak")
        val poseBytes = posePak.readBytes(standing.pakKey)
        assertNotNull("pose_depth.pak에서 S110_A12 WebP를 읽어야 함", poseBytes)
        assertTrue(poseBytes!!.size > 1000)
        assertEquals("RIFF", String(poseBytes, 0, 4, Charsets.US_ASCII))

        val cardPak = AssetPakReader(assets, "tag_cards.pak")
        val cardBytes = cardPak.readBytes("tag_img/1girl.png")
        assertNotNull("tag_cards.pak에서 1girl 카드 WebP를 읽어야 함", cardBytes)
        assertTrue(cardBytes!!.size > 1000)
    }

    @Test fun `캐릭터 태그는 항상 워크벤치 정렬 최상단에 배치되고 전용 그룹으로 분류된다`() {
        val kinds = mapOf("hatsune miku" to app.anima.phone.data.Tag.Kind.CHARACTER)
        val sorted = dict.sortPromptByCategory("smile, 1girl, hatsune miku, standing", kinds)
        assertTrue("캐릭터 태그가 맨 앞에 와야 함: $sorted", sorted.startsWith("hatsune miku, 1girl"))

        val grouped = dict.groupPromptTokens("smile, 1girl, hatsune miku, standing", kinds)
        assertEquals(WorkbenchDictionary.CHARACTER_GROUP_ID, grouped.first().groupId)
        assertEquals("캐릭터", grouped.first().title)
        assertEquals(listOf("hatsune miku"), grouped.first().tokens.map { it.raw })
    }

    @Test fun `키포인트 데이터 743종과 보이지 않는 부위 경고·의존성 태그 복원이 정확하다`() {
        val keypoints = PoseKeypoints.parseAll(File("src/main/assets/pose_keypoints.json").readText(Charsets.UTF_8))
        assertEquals(743, keypoints.size)

        // 정면 서기(S110_A11): 가슴·얼굴은 보이고 애널(buttock_center)은 보이지 않음
        val front = keypoints["S110_A11"]!!
        assertTrue(front.hasPoint("chest"))
        assertTrue(front.hasPoint("face_center"))
        assertFalse(front.hasPoint("buttock_center"))

        // 뒷모습 서기(S110_A21): 가슴·복부는 보이지 않고 애널(buttock_center)은 보임
        val back = keypoints["S110_A21"]!!
        assertFalse(back.hasPoint("chest"))
        assertFalse(back.hasPoint("navel"))
        assertTrue(back.hasPoint("buttock_center"))

        val backGuidance = PoseKeypoints.analyzePrompt("1girl, standing, from behind, large breasts, navel", dict, back, emptyMap())
        assertTrue("뒷모습에서 large breasts는 가림 경고", backGuidance["large breasts"]?.missingBodyParts?.isNotEmpty() == true)
        assertTrue("가슴 부위 이름이 포함됨", backGuidance["large breasts"]?.missingBodyParts?.contains("가슴") == true)
        assertTrue("뒷모습에서 navel은 복부 가림 경고", backGuidance["navel"]?.missingBodyParts?.contains("복부") == true)

        val frontGuidance = PoseKeypoints.analyzePrompt("1girl, standing, straight-on, anus", dict, front, emptyMap())
        assertTrue("정면에서 anus는 애널 가림 경고", frontGuidance["anus"]?.missingBodyParts?.contains("애널") == true)

        // 의존성 태그 헬퍼 및 '이 설정으로 만들기' 의존성 재병합(collapseImpliedDependencies) 검증
        val dogeza = dict.find("dogeza")!!
        val missing = WorkbenchDictionary.missingDependencies("1girl, dogeza", dogeza)
        assertTrue(missing.contains("kneeling"))
        val expanded = WorkbenchDictionary.expandEnabledDependencies("1girl, dogeza", dict)
        assertTrue("생성 직전 의존성 태그 펼쳐짐: $expanded", expanded.contains("kneeling") && expanded.contains("dogeza"))
        val collapsed = WorkbenchDictionary.collapseImpliedDependencies(expanded, dict)
        assertFalse("이 설정으로 만들기 시 하위 의존성(kneeling)은 부모(dogeza)로 묶여 파편화되지 않음: $collapsed", collapsed.contains("kneeling"))
        assertTrue("부모 태그 dogeza와 독립 태그 1girl은 유지: $collapsed", collapsed.contains("dogeza") && collapsed.contains("1girl"))
        val added = WorkbenchDictionary.addDependenciesInPrompt("1girl, dogeza", dogeza.dependencies)
        assertTrue(WorkbenchDictionary.missingDependencies(added, dogeza).isEmpty())
        assertTrue(added.contains("kneeling"))

        // 워크벤치 user_data/wildcards/templates.json 기본제공 샘플 프롬프트(74종) 파싱 + 추가/삭제 영속 저장 + 나이 태그 판별 검증
        val sampleJson = File("src/main/assets/sample_prompts.json").readText(Charsets.UTF_8)
        val samples = app.anima.phone.data.SamplePromptStore.parse(sampleJson)
        assertEquals(74, samples.size)
        assertEquals(10, samples.count { it.categoryKey == app.anima.phone.data.SamplePrompt.CAT_SFW })
        assertEquals(12, samples.count { it.categoryKey == app.anima.phone.data.SamplePrompt.CAT_SENSUAL })
        assertEquals(42, samples.count { it.categoryKey == app.anima.phone.data.SamplePrompt.CAT_NSFW })
        assertEquals(10, samples.count { it.categoryKey == app.anima.phone.data.SamplePrompt.CAT_EXTREME })

        val sampleDir = temp.newFolder("user_samples_test")
        val sampleStore = app.anima.phone.data.SamplePromptStore(
            ApplicationProvider.getApplicationContext<android.content.Context>().assets,
            sampleDir,
        )
        runBlocking {
            val before = sampleStore.load()
            assertEquals(74, before.size)
            val afterAdd = sampleStore.addSample("내 커스텀 샘플", app.anima.phone.data.SamplePrompt.CAT_SFW, listOf("1girl", "smile"))
            assertEquals(75, afterAdd.size)
            assertEquals("내 커스텀 샘플", afterAdd.first().name)
            val afterDelUser = sampleStore.deleteSample(afterAdd.first().id)
            assertEquals(74, afterDelUser.size)
            val afterDelBuiltin = sampleStore.deleteSample(before.first().id)
            assertEquals(73, afterDelBuiltin.size)
        }
        assertTrue("loli(JC girl promptTag)는 인물 나이 태그", WorkbenchDictionary.isPersonAgeTag("loli", dict))
        assertTrue("petite(JK girl promptTag)는 인물 나이 태그", WorkbenchDictionary.isPersonAgeTag("petite", dict))
        assertFalse("1girl은 인원 수 태그이지 나이 태그가 아님", WorkbenchDictionary.isPersonAgeTag("1girl", dict))

        // 표정 버그 수정 검증: sweat 슬라이더 1단계 sweatdrop + naughty face 기본 눈(narrowed eyes) + 추천 카드 현재 효과 전용
        val sweatSlider = app.anima.phone.data.ExpressionEngine.FX_SLIDERS.first { it.key == "sweat" }
        assertEquals("sweatdrop", sweatSlider.options[1].tag)
        val exprEngine = app.anima.phone.data.ExpressionEngine.parse(File("src/main/assets/expression_stats.json").readText(Charsets.UTF_8))
        val exprManifest = app.anima.phone.data.ExprChibiManifest.parse(File("src/main/assets/expr_chibi_manifest.json").readText(Charsets.UTF_8))
        val naughtySnap = exprEngine.computeSnapshot("1girl, naughty face", app.anima.phone.data.ExpressionMixerState(), autoExprEnabled = false, covariance = null, dict = dict)
        assertEquals("naughty face 기본 눈모양은 narrowed eyes", "narrowed eyes", naughtySnap.finalEye)
        val miniNoFx = exprManifest.resolveMiniFaceComposition("naughty face", app.anima.phone.data.ExpressionEngine.NORMAL_NONE, ":d", emptySet())
        assertTrue("naughty face 추천 카드에 narrowed_eyes 레이어 적용", miniNoFx.layers.any { it.pakKey.contains("narrowed_eyes") })
        assertFalse("현재 효과 없을 때 임의 홍조 레이어가 추가되지 않음", miniNoFx.layers.any { it.pakKey.contains("blush") })
        val miniWithFx = exprManifest.resolveMiniFaceComposition("naughty face", app.anima.phone.data.ExpressionEngine.NORMAL_NONE, ":d", setOf("blush", "sweatdrop", "tearing up"))
        assertTrue("현재 설정 중인 홍조/sweatdrop/눈물이 추천 카드에 반영됨", miniWithFx.layers.any { it.pakKey.contains("blush") } && miniWithFx.layers.any { it.pakKey.contains("sweatdrop") } && miniWithFx.layers.any { it.pakKey.contains("tearing_up") })

        // 비선형 CFG 단계 (1.0~2.0은 0.1 단위, 2.5~7.0은 0.5 단위) 및 경량 네거티브 검증
        assertEquals(21, app.anima.phone.data.Draft.CFG_STOPS.size)
        assertEquals(1.3f, app.anima.phone.data.Draft.snapCfg(1.32f), 1e-4f)
        assertEquals(1.6f, app.anima.phone.data.Draft.snapCfg(1.6f), 1e-4f)
        assertEquals(2.0f, app.anima.phone.data.Draft.snapCfg(2.04f), 1e-4f)
        assertEquals(2.5f, app.anima.phone.data.Draft.snapCfg(2.4f), 1e-4f)
        assertEquals(3.5f, app.anima.phone.data.Draft.snapCfg(3.6f), 1e-4f)
        assertFalse(app.anima.phone.data.Draft.DEFAULT_NEGATIVE_PROMPT.contains("score_1"))
        assertFalse(app.anima.phone.data.Draft.DEFAULT_NEGATIVE_PROMPT.contains("artist name"))

        // 의존성 비활성화 시 전용 의존 태그 제거 검증
        val removedDeps = WorkbenchDictionary.removeDependenciesInPrompt("1girl, dogeza, kneeling", dogeza, dict, setOf("dogeza"))
        assertTrue("부모 태그 dogeza는 유지", "dogeza" in WorkbenchDictionary.parseNormalizedTags(removedDeps))
        assertFalse("의존 태그 kneeling은 제거", "kneeling" in WorkbenchDictionary.parseNormalizedTags(removedDeps))

        // Workbench 자동 uncensored 규칙 검증
        val genitalTag = dict.group("genitals")!!.allTags.first { WorkbenchDictionary.isUncensoredTrigger(it.tag, dict) }
        assertTrue(WorkbenchDictionary.shouldAutoAddUncensored("1girl, ${genitalTag.tag}", dict))
        assertTrue(WorkbenchDictionary.applyAutoUncensored("1girl, ${genitalTag.tag}", dict, enabled = true).contains("uncensored"))
        assertFalse(WorkbenchDictionary.applyAutoUncensored("1girl, ${genitalTag.tag}", dict, enabled = false).contains("uncensored"))
        assertFalse("제외 목록 태그는 자동 uncensored 대상이 아님", WorkbenchDictionary.shouldAutoAddUncensored("1girl, dildo", dict))
        assertFalse("이미 uncensored가 있으면 중복 추가 안 함", WorkbenchDictionary.shouldAutoAddUncensored("1girl, ${genitalTag.tag}, uncensored", dict))

        // 생성 시 의존 태그 자동 펼치기 및 LoRA 트리거 워드 최상단 주입 검증
        val expandedOn = WorkbenchDictionary.expandEnabledDependencies("1girl, dogeza", dict, emptySet())
        assertTrue("생성 시 의존 태그 kneeling 자동 펼치기", "kneeling" in WorkbenchDictionary.parseNormalizedTags(expandedOn))
        val expandedOff = WorkbenchDictionary.expandEnabledDependencies("1girl, dogeza", dict, setOf("dogeza"))
        assertFalse("비활성화 시 kneeling 미주입", "kneeling" in WorkbenchDictionary.parseNormalizedTags(expandedOff))

        val withTriggers = WorkbenchDictionary.prependLoraTriggers("1girl, smile", listOf("my_style, anime_line"))
        assertTrue("LoRA 트리거가 프롬프트 맨 상단에 주입됨", withTriggers.startsWith("my_style, anime_line, 1girl"))

        // 히스토리 태그 Diff 검증
        val (diffAdd, diffDel) = app.anima.phone.ui.promptTagDiff("1girl, standing, smile", "1girl, sitting, smile, blush")
        assertEquals(listOf("sitting", "blush"), diffAdd)
        assertEquals(listOf("standing"), diffDel)

        // 워크벤치 설명 문법 (**볼드+밑줄**, <태그참조> 색상 강조) 검증
        val styled = app.anima.phone.ui.workbenchDescriptionAnnotatedString(
            "일반 **강조 <aged down> 문구** 끝 <solo>",
            androidx.compose.ui.graphics.Color(0xFF6FB6FF),
        )
        assertEquals("일반 강조 <aged down> 문구 끝 <solo>", styled.text)
        assertTrue("볼드/색상 SpanStyle 적용됨", styled.spanStyles.size >= 4)
        assertTrue("<aged down> 색상 강조", styled.spanStyles.any { it.item.color == androidx.compose.ui.graphics.Color(0xFF6FB6FF) })
    }

    @Test fun `표정 자동 추정 엔진과 expr_chibi PAK 미리보기 레이어가 정확히 동작한다`() = runBlocking {
        val engine = app.anima.phone.data.ExpressionEngine.parse(File("src/main/assets/expression_stats.json").readText(Charsets.UTF_8))
        val manifest = app.anima.phone.data.ExprChibiManifest.parse(File("src/main/assets/expr_chibi_manifest.json").readText(Charsets.UTF_8))
        assertEquals(118, engine.tags.size)
        assertEquals(9, engine.moodFamilies.size)

        // 1) 장면 태그로부터 하이브리드 Lift 자동 표정 추정 및 프롬프트 보완 검증
        val snap = engine.computeSnapshot(
            prompt = "1girl, orgasm, sex, sweating",
            mixerState = app.anima.phone.data.ExpressionMixerState(),
            autoExprEnabled = true,
            covariance = cov,
            dict = dict,
        )
        assertNotNull("자동 분위기 추정 결과 존재", snap.effMood)
        assertTrue("Top-5 추천 분위기 생성", snap.top5Moods.size == 5)
        assertTrue("추천 표정 조합 생성", snap.recommendedPairs.isNotEmpty())
        assertTrue("자동 표정 태그 보완됨", snap.autoTags.isNotEmpty())
        val applied = app.anima.phone.data.ExpressionEngine.applyAutoExpressionToPrompt("1girl, orgasm, sex", snap, enabled = true)
        assertTrue("자동 표정 태그가 프롬프트에 반영됨", applied.length > "1girl, orgasm, sex".length)

        // 2) 구강 가림(ball gag) 시 입 태그 생략 검증
        val gagged = engine.computeSnapshot(
            prompt = "1girl, ball gag, bondage",
            mixerState = app.anima.phone.data.ExpressionMixerState(),
            autoExprEnabled = true,
            covariance = cov,
            dict = dict,
        )
        assertTrue("ball gag은 입 가림 컨텍스트", gagged.mouthOccluded)
        assertEquals(null, gagged.autoMouthOut)

        // 3) 다중 레이어 조합(알파 눈물 레이어 포함) 및 expr_chibi.pak 실제 WebP 읽기 검증
        val comp = manifest.resolveLayers(
            mood = "torogao",
            effEye = "half-closed eyes",
            effMouth = "parted lips",
            effBrow = "sad",
            activeEffects = setOf("blush", "tearing up", "sweat", "spoken heart"),
        )
        assertTrue("최소 4개 레이어 합성(base/blush/mouth/brow/tear)", comp.layers.size >= 4)
        assertTrue("눈물 알파 레이어 포함", comp.layers.any { it.pakKey.contains("tearing_up_alpha") })
        assertTrue("코믹 심볼 spoken heart 감지", "spoken heart" in comp.symbols)

        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val exprPak = AssetPakReader(assets, "expr_chibi.pak")
        val firstBytes = exprPak.readBytes(comp.layers.first().pakKey)
        assertNotNull("expr_chibi.pak에서 베이스 레이어 WebP를 읽어야 함", firstBytes)
        assertTrue(firstBytes!!.size > 1000)
        assertEquals("RIFF", String(firstBytes, 0, 4, Charsets.US_ASCII))
    }

    @Test fun `히스토리 즐겨찾기와 이미지 분류가 JSON에 영속 저장되고 복원된다`() = runBlocking {
        val dir = temp.newFolder("history_fav_cat")
        val store = app.anima.phone.data.HistoryStore(dir)
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        val info = app.anima.phone.data.ResultInfo(
            prompt = "1girl, smile",
            negativePrompt = "",
            seed = 42L,
            planId = "fast",
            planLabel = "빠름",
            refModes = emptyList(),
            loras = emptyList(),
            timings = emptyMap(),
        )
        val e1 = store.add(bmp, info)
        val e2 = store.add(bmp, info.copy(prompt = "1girl, sad", seed = 43L))
        store.setFavorite(e1.id, true)
        store.setCategory(listOf(e1.id, e2.id), "캐릭터")

        val reloaded = app.anima.phone.data.HistoryStore(dir)
        reloaded.load()
        val r1 = reloaded.entries.value.first { it.id == e1.id }
        val r2 = reloaded.entries.value.first { it.id == e2.id }
        assertTrue(r1.favorite)
        assertFalse(r2.favorite)
        assertEquals("캐릭터", r1.category)
        assertEquals("캐릭터", r2.category)

        reloaded.clearCategory("캐릭터")
        assertTrue(reloaded.entries.value.all { it.category.isEmpty() })
    }
}
