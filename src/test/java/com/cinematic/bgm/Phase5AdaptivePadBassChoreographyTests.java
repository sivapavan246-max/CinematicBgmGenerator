package com.cinematic.bgm;

import com.cinematic.bgm.engine.CinematicEngineCore;
import com.cinematic.bgm.engine.CinematicEngineCore.*;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine;
import com.cinematic.bgm.engine.OrchestrationIntelligenceEngine.*;
import org.junit.jupiter.api.Test;

import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5.2.4 regression and verification suite covering:
 * - Adaptive Pad Intelligence (register yield, Beat-3 reattack elimination, open dyads, delayed blooms, tacet breathing)
 * - Adaptive Bass Intelligence (pedal foundations, cadential walks, archetype-aware rhythmic styles, low-end discipline)
 * - Genuine CALL_AND_RESPONSE dialogue (phrase/breath rotation, Piano LH tacet breathing, motif-linked Cello/Strings answers)
 * - Section choreography (staggered Intro entries and Resolution thinning)
 * - Determinism, execution-order independence, RH preservation, all 13 ScaleType diatonicity, MIDI/MusicXML integrity.
 */
class Phase5AdaptivePadBassChoreographyTests {

    private static final String[] A_MINOR = {"A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E"};
    private static final String[] D_DORIAN = {"D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G", "A"};
    private static final String[] CSHARP_PHRYGIAN = {"C#", "D", "E", "F#", "G#", "A", "B", "C#", "D", "E", "F#", "G#"};

    private EngineConfig configFor(String[] notes, String mood, int bpm, int bars, String archetype) {
        EngineConfig cfg = new EngineConfig();
        cfg.notes = notes;
        cfg.bpm = bpm;
        cfg.mood = mood;
        cfg.bars = bars;
        cfg.melodiesToGenerate = 1;
        cfg.motifEnabled = true;
        cfg.motifLength = 4;
        cfg.motifVariation = 2;
        cfg.addStrings = true;
        cfg.addCello = true;
        cfg.addPads = true;
        cfg.addBass = true;
        cfg.archetype = archetype;
        return cfg;
    }

    // 1. Adaptive Pad under low-mid congestion + register placement above Bass/Cello
    @Test
    void padAdaptsToLowMidCongestionAndYieldsLowMidRoom() {
        EngineConfig cfg = configFor(D_DORIAN, "EPIC", 88, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 52401L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

        int[] prevPad = null;
        int congestionDyadsSeen = 0;
        for (BarOrchestrationState st : states) {
            EffectiveRegisterWindow padWin = st.registerWindowFor(InstrumentId.PAD);
            if (st.lowMidCongestionRisk) {
                assertTrue(padWin.minMidi() >= 55,
                    "Pad window minMidi should rise >= 55 when lowMidCongestionRisk at bar " + st.barNumber);
            }
            PadTextureStyle style = OrchestrationIntelligenceEngine.selectPadTextureStyle(st, st.trackRandom(InstrumentId.PAD));
            PadBarResult res = OrchestrationIntelligenceEngine.buildPadBar(st, prevPad);
            prevPad = res.lastVoices();

            if (st.lowMidCongestionRisk && st.activation.padActive() && st.sectionRole != SectionRole.CLIMAX) {
                assertTrue(style == PadTextureStyle.UPPER_OPEN_DYAD || style == PadTextureStyle.DELAYED_BLOOM || style == PadTextureStyle.TACET,
                    "Congested non-climax bar should avoid dense low triad, got " + style);
                if (style == PadTextureStyle.UPPER_OPEN_DYAD) {
                    congestionDyadsSeen++;
                    assertEquals(2, res.notes().size(), "UPPER_OPEN_DYAD should emit 2 upper voices");
                    for (TrackNoteInfo n : res.notes()) {
                        assertTrue(n.pitch >= 55, "Open dyad voice must stay >= 55 (got " + n.pitch + ")");
                    }
                }
            }
        }
        assertTrue(congestionDyadsSeen >= 1, "Expected at least one UPPER_OPEN_DYAD bar in 16-bar SYMPHONIC_SWELL");
    }

    // 2. Eliminates unnatural Beat-3 slow-pad reattacks
    @Test
    void padEliminatesChoppyBeat3ReattacksDuringHalfBarSwell() {
        for (ArrangementArchetype arch : List.of(
                ArrangementArchetype.SYMPHONIC_SWELL,
                ArrangementArchetype.DRIVING_OSTINATO)) {
            for (int bars : new int[]{8, 16}) {
                EngineConfig cfg = configFor(D_DORIAN, "EPIC", 94, bars, arch.name());
                CinematicEngineCore core = new CinematicEngineCore(cfg, 52402L + bars);
                Composition comp = core.compose();
                ArrangementData arr = core.buildArrangementData(comp);

                List<TrackNoteInfo> padNotes = arr.notes.stream()
                    .filter(n -> "pad".equals(n.track) && n.pitch >= 0)
                    .toList();
                assertFalse(padNotes.isEmpty(), arch + " (" + bars + "b) should emit Pad notes");

                for (TrackNoteInfo pn : padNotes) {
                    double beatInBar = Math.floorMod((long) Math.round(pn.startBeat * 2), 8) / 2.0;
                    assertNotEquals(2.0, beatInBar, 0.01,
                        "Pad must never reattack at Beat 3 inside " + arch + " (" + bars + "b) bar " + pn.bar);
                }

                // Verify CC11 swell automation replaces beat-3 reattacks during Climax
                boolean hasClimaxPadCc11 = arr.expressionEvents.stream()
                    .anyMatch(e -> "pad".equals(e.track) && e.controller == 11);
                assertTrue(hasClimaxPadCc11, "Pad should use CC11 expression automation in " + arch);
            }
        }
    }

    // 3. Delayed bloom and breath-space Pad textures
    @Test
    void padSupportsDelayedBloomAndCallAndResponseTacetBreathing() {
        EngineConfig cfg = configFor(A_MINOR, "EMOTIONAL", 84, 16, ArrangementArchetype.CALL_AND_RESPONSE.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 52403L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

        int tacetCount = 0;
        int delayedCount = 0;
        int[] prevPad = null;
        for (BarOrchestrationState st : states) {
            PadTextureStyle style = OrchestrationIntelligenceEngine.selectPadTextureStyle(st, st.trackRandom(InstrumentId.PAD));
            PadBarResult res = OrchestrationIntelligenceEngine.buildPadBar(st, prevPad);
            prevPad = res.lastVoices();
            if (!st.activation.padActive() || style == PadTextureStyle.TACET) {
                tacetCount++;
                assertTrue(res.notes().isEmpty());
            } else if (style == PadTextureStyle.DELAYED_BLOOM) {
                delayedCount++;
                for (TrackNoteInfo n : res.notes()) {
                    assertEquals(st.barStartTick + CinematicEngineCore.PPQ, n.startTick,
                        "DELAYED_BLOOM should enter on Beat 2 cleanly");
                    assertEquals(6, n.eighths);
                }
            }
        }
        assertTrue(tacetCount >= 1 || delayedCount >= 1,
            "16-bar CALL_AND_RESPONSE must use TACET or DELAYED_BLOOM Pad breathing (tacet=" + tacetCount + ", delayed=" + delayedCount + ")");
    }

    // 4-9. Adaptive Bass Intelligence tests
    @Test
    void bassAdaptsRhythmWalksAndBoundsCleanlyAcrossArchetypes() {
        Map<ArrangementArchetype, Set<BassPhraseStyle>> observedByArch = new EnumMap<>(ArrangementArchetype.class);
        Map<ArrangementArchetype, Integer> noteCountByArch = new EnumMap<>(ArrangementArchetype.class);

        for (ArrangementArchetype arch : ArrangementArchetype.values()) {
            Set<BassPhraseStyle> styles = EnumSet.noneOf(BassPhraseStyle.class);
            int bassCount = 0;
            EngineConfig cfg = configFor(D_DORIAN, "EPIC", 104, 16, arch.name());
            CinematicEngineCore core = new CinematicEngineCore(cfg, 52410L + arch.ordinal());
            Composition comp = core.compose();
            List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);
            ArrangementData arr = core.buildArrangementData(comp);

            int prevBass = -1;
            for (BarOrchestrationState st : states) {
                BassPhraseStyle style = OrchestrationIntelligenceEngine.selectBassPhraseStyle(st, st.trackRandom(InstrumentId.BASS));
                styles.add(style);
                BassBarResult res = OrchestrationIntelligenceEngine.buildBassBar(st, prevBass);
                prevBass = res.lastPitch();
                bassCount += res.notes().size();

                for (TrackNoteInfo bn : res.notes()) {
                    assertTrue(bn.pitch >= 28 && bn.pitch <= 52,
                        arch + " bass out of safe floor/ceiling [28..52]: " + bn.pitch);
                    assertTrue(bn.eighths >= 2,
                        arch + " bass must avoid cluttered 1-eighth low-register notes (got " + bn.eighths + ")");
                    assertTrue(st.scalePitchClasses.contains(Math.floorMod(bn.pitch, 12)),
                        arch + " bass emitted non-scale pitch " + bn.noteName);
                }
                if (st.finalBar && st.activation.bassActive()) {
                    assertEquals(BassPhraseStyle.PEDAL_FOUNDATION, style, "Final bar bass must ground on PEDAL_FOUNDATION");
                    assertEquals(st.chord.toTriadArray()[0], Math.floorMod(res.notes().get(0).pitch, 12),
                        "Final bass must resolve to tonic chord root");
                }
            }
            observedByArch.put(arch, styles);
            noteCountByArch.put(arch, bassCount);

            List<TrackNoteInfo> finalBass = arr.notes.stream()
                .filter(n -> "bass".equals(n.track) && n.bar == 16 && n.pitch >= 0).toList();
            assertFalse(finalBass.isEmpty(), arch + " final bar bass missing");
        }

        assertTrue(observedByArch.get(ArrangementArchetype.DRIVING_OSTINATO).contains(BassPhraseStyle.DRIVING_QUARTER_PULSE)
                || observedByArch.get(ArrangementArchetype.DRIVING_OSTINATO).contains(BassPhraseStyle.DRIVING_DOTTED_DRIVE),
            "DRIVING_OSTINATO should trigger driving bass phrase styles");
        assertTrue(observedByArch.get(ArrangementArchetype.AMBIENT_DRIFT).contains(BassPhraseStyle.PEDAL_FOUNDATION));
        assertTrue(noteCountByArch.get(ArrangementArchetype.DRIVING_OSTINATO) > noteCountByArch.get(ArrangementArchetype.AMBIENT_DRIFT),
            "DRIVING_OSTINATO bass must have more rhythmic events than AMBIENT_DRIFT");
    }

    @Test
    void bassCadentialApproachWalkLeadsTowardNextChordRoot() {
        EngineConfig cfg = configFor(A_MINOR, "EPIC", 92, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 52420L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

        int walksVerified = 0;
        int prevBass = -1;
        for (BarOrchestrationState st : states) {
            BassPhraseStyle style = OrchestrationIntelligenceEngine.selectBassPhraseStyle(st, st.trackRandom(InstrumentId.BASS));
            BassBarResult res = OrchestrationIntelligenceEngine.buildBassBar(st, prevBass);
            prevBass = res.lastPitch();
            if (style == BassPhraseStyle.CADENTIAL_APPROACH_WALK && res.notes().size() >= 2) {
                TrackNoteInfo lastApproach = res.notes().get(res.notes().size() - 1);
                assertTrue(st.scalePitchClasses.contains(Math.floorMod(lastApproach.pitch, 12)));
                assertNotEquals(res.notes().get(0).pitch, lastApproach.pitch,
                    "Cadential approach should step away from bar root toward next chord");
                walksVerified++;
            }
        }
        assertTrue(walksVerified >= 1, "Expected at least 1 CADENTIAL_APPROACH_WALK bar across 16-bar cue");
    }

    // 10-12. Genuine CALL_AND_RESPONSE + Piano LH breathing + motif-linked responses
    @Test
    void callAndResponseRotatesPhraseRolesBeyondModuloAndLinksMotifContours() {
        EngineConfig cfg = configFor(A_MINOR, "EMOTIONAL", 86, 16, ArrangementArchetype.CALL_AND_RESPONSE.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 52430L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);

        Set<DialogueRole> seenRoles = EnumSet.noneOf(DialogueRole.class);
        List<DialogueRole> sequence = new ArrayList<>();
        int tacetLhBars = 0;
        int prevStr = -1;
        int[] prevSwell = null;
        int prevCello = -1;
        int prevLh = -1;

        for (BarOrchestrationState st : states) {
            seenRoles.add(st.dialogue.role());
            sequence.add(st.dialogue.role());

            PianoBarResult pRes = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, prevLh);
            prevLh = pRes.lastLhAnchor();
            if (pRes.style() == PianoAccompanimentStyle.TACET_BREATH) {
                tacetLhBars++;
                long expectedSoundingRh = st.pianoLeadEvents.stream().filter(n -> n.pitch >= 0).count();
                assertEquals(expectedSoundingRh, pRes.notes().stream().filter(n -> n.pitch >= 0).count(),
                    "TACET_BREATH should emit only sounding RH notes at bar " + st.barNumber);
            }

            if (st.activation.stringsActive()) {
                StringsBarResult sRes = OrchestrationIntelligenceEngine.buildStringsBar(st, prevStr, prevSwell);
                prevStr = sRes.lastPitch();
                prevSwell = sRes.lastSwellVoices();
                for (TrackNoteInfo n : sRes.notes()) {
                    assertTrue(st.scalePitchClasses.contains(Math.floorMod(n.pitch, 12)),
                        "Strings dialogue response must stay diatonic");
                }
            }
            if (st.activation.celloActive()) {
                CelloBarResult cRes = OrchestrationIntelligenceEngine.buildCelloBar(st, prevCello);
                prevCello = cRes.lastPitch();
                for (TrackNoteInfo n : cRes.notes()) {
                    assertTrue(st.scalePitchClasses.contains(Math.floorMod(n.pitch, 12)),
                        "Cello dialogue response must stay diatonic");
                }
            }
        }

        // Verify dialogue rotation uses multiple roles rather than binary modulo
        assertTrue(seenRoles.contains(DialogueRole.PIANO_CALL));
        assertTrue(seenRoles.contains(DialogueRole.CELLO_RESPONSE) || seenRoles.contains(DialogueRole.BREATH_EXCHANGE));
        assertTrue(seenRoles.contains(DialogueRole.STRINGS_RESPONSE) || seenRoles.contains(DialogueRole.CONVERGENT_TUTTI));
        assertTrue(seenRoles.size() >= 3, "Expected rich dialogue role variety, got " + seenRoles);
        assertTrue(tacetLhBars >= 2, "Expected Piano LH TACET_BREATH bars during Cello/Strings replies");

        boolean strictAlternation = true;
        for (int i = 2; i < sequence.size() - 2; i++) {
            if (sequence.get(i) != sequence.get(i % 2)) {
                strictAlternation = false;
                break;
            }
        }
        assertFalse(strictAlternation, "Dialogue sequence must not collapse to naive bar % 2 alternation: " + sequence);
    }

    @Test
    void callAndResponseTriggersStringsResponseAfterPianoPhraseAndPreservesRhAndCello() {
        EngineConfig cfg = configFor(A_MINOR, "EMOTIONAL", 86, 16, ArrangementArchetype.CALL_AND_RESPONSE.name());
        CinematicEngineCore core = new CinematicEngineCore(cfg, 52430L);
        Composition comp = core.compose();
        List<BarOrchestrationState> states = core.buildBarStatesForComposition(comp);
        ArrangementData arr = core.buildArrangementData(comp);

        int stringsResponderBars = 0;
        int celloResponderBars = 0;
        List<String> trace = new ArrayList<>(16);

        for (BarOrchestrationState st : states) {
            trace.add("Bar " + st.barNumber + "(" + st.sectionRole + "): "
                + st.dialogue.role() + "/" + st.dialogue.responder() + "@" + st.dialogue.responseStartEighth() + "e");

            boolean isStringsResponder = st.dialogue.role() == DialogueRole.STRINGS_RESPONSE
                || (st.dialogue.role() == DialogueRole.BREATH_EXCHANGE && st.dialogue.responder() == InstrumentId.STRINGS);
            if (isStringsResponder) {
                stringsResponderBars++;
                assertTrue(st.activation.stringsActive(), "Strings must be active on Strings-responder bar " + st.barNumber);
                assertEquals(StringsPhraseStyle.PHRASE_RESPONSE,
                    OrchestrationIntelligenceEngine.selectStringsPhraseStyle(st, st.trackRandom(InstrumentId.STRINGS)),
                    "Strings responder bar should use PHRASE_RESPONSE");

                List<TrackNoteInfo> barStrings = arr.notes.stream()
                    .filter(n -> "strings".equals(n.track) && n.bar == st.barNumber && n.pitch >= 0)
                    .sorted(Comparator.comparingLong(n -> n.startTick))
                    .toList();
                assertFalse(barStrings.isEmpty(), "Strings response bar " + st.barNumber + " must emit Strings notes");

                long expectedEarliestTick = st.barStartTick
                    + (long) st.dialogue.responseStartEighth() * CinematicEngineCore.EIGHTH;
                assertTrue(st.dialogue.responseStartEighth() >= 2,
                    "Strings response must follow Piano phrase/rest onset (got " + st.dialogue.responseStartEighth() + "e)");
                assertTrue(barStrings.get(0).startTick >= expectedEarliestTick,
                    "Strings response must begin at or after intended Piano phrase/rest position at bar " + st.barNumber);
            }

            boolean isCelloResponder = st.dialogue.role() == DialogueRole.CELLO_RESPONSE
                || (st.dialogue.role() == DialogueRole.BREATH_EXCHANGE && st.dialogue.responder() == InstrumentId.CELLO);
            if (isCelloResponder) {
                celloResponderBars++;
                assertTrue(st.activation.celloActive(), "Cello must be active on Cello-responder bar " + st.barNumber);
                List<TrackNoteInfo> barCello = arr.notes.stream()
                    .filter(n -> "cello".equals(n.track) && n.bar == st.barNumber && n.pitch >= 0)
                    .sorted(Comparator.comparingLong(n -> n.startTick))
                    .toList();
                assertTrue(barCello.size() >= 2, "Cello response bar " + st.barNumber + " must play a multi-note reply");
                if (st.dialogue.role() == DialogueRole.CELLO_RESPONSE) {
                    long expectedCelloEarliest = st.barStartTick
                        + (long) st.dialogue.responseStartEighth() * CinematicEngineCore.EIGHTH;
                    assertTrue(barCello.get(0).startTick >= expectedCelloEarliest,
                        "CELLO_RESPONSE must enter after Beat 1 call at bar " + st.barNumber);
                }
            }
        }

        assertTrue(stringsResponderBars >= 1,
            "Expected at least one explicit Strings responder bar in CALL_AND_RESPONSE trace: " + trace);
        assertTrue(celloResponderBars >= 4,
            "Expected active Cello responder bars alongside Strings responses: " + trace);

        // Verify Piano RH pitches, timings, and velocities remain 100% unchanged
        List<TrackNoteInfo> pianoNotes = arr.notes.stream()
            .filter(n -> "piano".equals(n.track) && n.pitch >= 0)
            .toList();
        long tickCursor = 0L;
        for (int b = 0; b < comp.bars.size(); b++) {
            final int barNum = b + 1;
            for (NoteEvent rh : comp.bars.get(b)) {
                if (rh.pitch >= 0) {
                    final long exactTick = tickCursor;
                    assertTrue(pianoNotes.stream().anyMatch(pn ->
                            pn.bar == barNum
                            && pn.startTick == exactTick
                            && pn.pitch == rh.pitch
                            && pn.velocity == rh.velocity),
                        "Piano RH note at bar " + barNum + " tick " + exactTick + " must remain completely unchanged");
                }
                tickCursor += rh.eighths * (long) CinematicEngineCore.EIGHTH;
            }
        }
    }

    // 13. Section choreography staggered Intro entries and Resolution thinning
    @Test
    void sectionChoreographyStaggersIntroEntriesAndThinsResolutionAcrossArchetypes() {
        EngineConfig intimateCfg = configFor(A_MINOR, "EMOTIONAL", 82, 16, ArrangementArchetype.INTIMATE_SOLO_BUILD.name());
        CinematicEngineCore intCore = new CinematicEngineCore(intimateCfg, 52440L);
        List<BarOrchestrationState> intStates = intCore.buildBarStatesForComposition(intCore.compose());

        BarOrchestrationState bar1 = intStates.get(0);
        assertTrue(bar1.activation.pianoActive());
        assertFalse(bar1.activation.stringsActive(), "INTIMATE bar 1 must not start Strings");
        assertFalse(bar1.activation.bassActive(), "INTIMATE bar 1 must not start Bass");
        assertFalse(bar1.activation.padActive(), "INTIMATE bar 1 (16b) must stagger Pad entry");

        EngineConfig symCfg = configFor(D_DORIAN, "EPIC", 92, 16, ArrangementArchetype.SYMPHONIC_SWELL.name());
        CinematicEngineCore symCore = new CinematicEngineCore(symCfg, 52441L);
        List<BarOrchestrationState> symStates = symCore.buildBarStatesForComposition(symCore.compose());

        assertFalse(symStates.get(0).activation.padActive(), "SYMPHONIC 16b bar 1 staggers Pad");
        assertFalse(symStates.get(0).activation.bassActive(), "SYMPHONIC 16b bar 1 staggers Bass");
        assertTrue(symStates.stream().filter(s -> s.sectionRole == SectionRole.CLIMAX).allMatch(
            s -> s.activation.pianoActive() && s.activation.stringsActive() && s.activation.celloActive()
                && s.activation.padActive() && s.activation.bassActive()),
            "SYMPHONIC CLIMAX brings all 5 tracks online");
        assertFalse(symStates.get(15).activation.stringsActive(),
            "SYMPHONIC 16b final bar thins Strings for staggered Resolution finish");
    }

    // 14-15. Determinism and cross-track order independence
    @Test
    void orchestrationIsDeterministicAndOrderIndependentForAll524Features() {
        for (ArrangementArchetype arch : List.of(
                ArrangementArchetype.CALL_AND_RESPONSE,
                ArrangementArchetype.DRIVING_OSTINATO,
                ArrangementArchetype.SYMPHONIC_SWELL)) {
            EngineConfig c1 = configFor(D_DORIAN, "EPIC", 96, 16, arch.name());
            EngineConfig c2 = configFor(D_DORIAN, "EPIC", 96, 16, arch.name());

            CinematicEngineCore e1 = new CinematicEngineCore(c1, 52450L);
            CinematicEngineCore e2 = new CinematicEngineCore(c2, 52450L);

            ArrangementData a1 = e1.buildArrangementData(e1.compose());
            ArrangementData a2 = e2.buildArrangementData(e2.compose());
            assertEquals(a1.notes.size(), a2.notes.size());
            for (int i = 0; i < a1.notes.size(); i++) {
                TrackNoteInfo n1 = a1.notes.get(i);
                TrackNoteInfo n2 = a2.notes.get(i);
                assertEquals(n1.track, n2.track);
                assertEquals(n1.startTick, n2.startTick);
                assertEquals(n1.pitch, n2.pitch);
                assertEquals(n1.velocity, n2.velocity);
            }

            List<BarOrchestrationState> states = e1.buildBarStatesForComposition(e1.compose());
            int pStrA = -1, pBassA = -1, pCelA = -1, pLhA = -1;
            int[] pSwellA = null, pPadA = null;
            int pStrB = -1, pBassB = -1, pCelB = -1, pLhB = -1;
            int[] pSwellB = null, pPadB = null;

            for (BarOrchestrationState st : states) {
                PianoBarResult piA = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, pLhA);
                pLhA = piA.lastLhAnchor();
                StringsBarResult stA = OrchestrationIntelligenceEngine.buildStringsBar(st, pStrA, pSwellA);
                pStrA = stA.lastPitch();
                pSwellA = stA.lastSwellVoices();
                CelloBarResult ceA = OrchestrationIntelligenceEngine.buildCelloBar(st, pCelA);
                pCelA = ceA.lastPitch();
                PadBarResult paA = OrchestrationIntelligenceEngine.buildPadBar(st, pPadA);
                pPadA = paA.lastVoices();
                BassBarResult baA = OrchestrationIntelligenceEngine.buildBassBar(st, pBassA);
                pBassA = baA.lastPitch();

                // Reverse execution order
                BassBarResult baB = OrchestrationIntelligenceEngine.buildBassBar(st, pBassB);
                pBassB = baB.lastPitch();
                PadBarResult paB = OrchestrationIntelligenceEngine.buildPadBar(st, pPadB);
                pPadB = paB.lastVoices();
                CelloBarResult ceB = OrchestrationIntelligenceEngine.buildCelloBar(st, pCelB);
                pCelB = ceB.lastPitch();
                StringsBarResult stB = OrchestrationIntelligenceEngine.buildStringsBar(st, pStrB, pSwellB);
                pStrB = stB.lastPitch();
                pSwellB = stB.lastSwellVoices();
                PianoBarResult piB = OrchestrationIntelligenceEngine.buildPianoBarWithCarry(st, pLhB);
                pLhB = piB.lastLhAnchor();

                assertEquals(piA.notes().size(), piB.notes().size());
                assertEquals(stA.notes().size(), stB.notes().size());
                assertEquals(ceA.notes().size(), ceB.notes().size());
                assertEquals(paA.notes().size(), paB.notes().size());
                assertEquals(baA.notes().size(), baB.notes().size());
            }
        }
    }

    // 16-18. All 13 ScaleTypes diatonic across all 5 tracks + Piano RH preserved + valid MIDI & MusicXML export
    @Test
    void all13ScaleFamiliesStayDiatonicResolveCleanlyAndExportValidMidiAndMusicXml() throws Exception {
        record ScaleEntry(ScaleType type, String[] notes) {}
        List<ScaleEntry> scales = List.of(
            new ScaleEntry(ScaleType.MAJOR, new String[]{"C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F", "G"}),
            new ScaleEntry(ScaleType.NATURAL_MINOR, A_MINOR),
            new ScaleEntry(ScaleType.HARMONIC_MINOR, new String[]{"E", "F#", "G", "A", "B", "C", "D#", "E", "F#", "G", "A", "B"}),
            new ScaleEntry(ScaleType.MELODIC_MINOR, new String[]{"A", "B", "C", "D", "E", "F#", "G#", "A", "B", "C", "D", "E"}),
            new ScaleEntry(ScaleType.DORIAN, D_DORIAN),
            new ScaleEntry(ScaleType.PHRYGIAN, CSHARP_PHRYGIAN),
            new ScaleEntry(ScaleType.LYDIAN, new String[]{"F", "G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C"}),
            new ScaleEntry(ScaleType.MIXOLYDIAN, new String[]{"G", "A", "B", "C", "D", "E", "F", "G", "A", "B", "C", "D"}),
            new ScaleEntry(ScaleType.LOCRIAN, new String[]{"B", "C", "D", "E", "F", "G", "A", "B", "C", "D", "E", "F"}),
            new ScaleEntry(ScaleType.MAJOR_HEXATONIC, new String[]{"Bb", "C", "D", "F", "G", "A", "Bb", "C", "D", "F", "G", "A"}),
            new ScaleEntry(ScaleType.MAJOR_PENTATONIC, new String[]{"D", "E", "F#", "A", "B", "D", "E", "F#", "A", "B", "D", "E"}),
            new ScaleEntry(ScaleType.MINOR_PENTATONIC, new String[]{"F#", "A", "B", "C#", "E", "F#", "A", "B", "C#", "E", "F#", "A"}),
            new ScaleEntry(ScaleType.CUSTOM, new String[]{"C", "Db", "E", "F", "G", "Ab", "B", "C", "Db", "E", "F", "G"})
        );

        Set<ScaleType> coveredTypes = EnumSet.noneOf(ScaleType.class);
        for (int i = 0; i < scales.size(); i++) {
            ScaleEntry entry = scales.get(i);
            ArrangementArchetype arch = ArrangementArchetype.values()[i % ArrangementArchetype.values().length];
            EngineConfig cfg = configFor(entry.notes(), "EMOTIONAL", 86, 16, arch.name());
            CinematicEngineCore engine = new CinematicEngineCore(cfg, 52470L + i);
            assertEquals(entry.type(), engine.getScaleType());
            coveredTypes.add(engine.getScaleType());

            Set<Integer> allowedPcs = new HashSet<>();
            for (String s : entry.notes()) allowedPcs.add(CinematicEngineCore.noteToPc(s));

            Composition comp = engine.compose();
            ArrangementData arr = engine.buildArrangementData(comp);

            // Piano RH preserved identically
            List<TrackNoteInfo> pianoNotes = arr.notes.stream()
                .filter(n -> "piano".equals(n.track) && n.pitch >= 0).toList();
            long t = 0L;
            for (List<NoteEvent> bar : comp.bars) {
                for (NoteEvent rh : bar) {
                    if (rh.pitch >= 0) {
                        final long tick = t;
                        assertTrue(pianoNotes.stream().anyMatch(
                            p -> p.startTick == tick && p.pitch == rh.pitch && p.velocity == rh.velocity),
                            "RH note altered for scale " + engine.getScaleType());
                    }
                    t += rh.eighths * (long) CinematicEngineCore.EIGHTH;
                }
            }

            for (TrackNoteInfo n : arr.notes) {
                if (n.pitch >= 0) {
                    assertTrue(allowedPcs.contains(Math.floorMod(n.pitch, 12)),
                        "Scale " + engine.getScaleType() + " track " + n.track + " non-diatonic pitch " + n.noteName);
                }
            }

            // Tonic cadence resolution
            List<NoteEvent> lastBar = comp.bars.get(15);
            assertEquals(engine.getTonic(), Math.floorMod(lastBar.get(lastBar.size() - 1).pitch, 12));

            // Valid 5-track MIDI and MusicXML export
            byte[] midi = engine.writeMidiFromArrangement(arr);
            Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midi));
            assertEquals(5, seq.getTracks().length);
            String xml = engine.writeMusicXmlToString(comp, entry.type().name());
            assertTrue(xml.contains("<score-partwise") && xml.contains("<measure number=\"16\">"),
                "MusicXML missing measures for " + arch);
        }
        assertEquals(ScaleType.values().length, coveredTypes.size(), "All 13 ScaleType families must be covered");
    }
}
