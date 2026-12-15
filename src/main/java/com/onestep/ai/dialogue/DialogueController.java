package com.onestep.ai.dialogue;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F1310 / F1324 방안 D 짧은 대화 API 컨트롤러.
 */
@RestController
@RequestMapping("/api/ai/dialogue/sessions")
public class DialogueController {

    private final DialogueSessionService dialogueSessionService;

    public DialogueController(DialogueSessionService dialogueSessionService) {
        this.dialogueSessionService = dialogueSessionService;
    }

    @PostMapping("/draft")
    public CreateDraftResponse createDraft(@RequestBody(required = false) CreateDraftRequest request) {
        return dialogueSessionService.createDraft(request);
    }

    @PostMapping("/{sessionId}/refine")
    public RefineTurnResponse refineTurn(
            @PathVariable Long sessionId,
            @RequestBody(required = false) RefineTurnRequest request
    ) {
        return dialogueSessionService.refineOnWrongOrUnknown(sessionId, request);
    }

    @PostMapping("/{sessionId}/next-turn")
    public NextTurnResponse nextTurn(
            @PathVariable Long sessionId,
            @RequestBody(required = false) NextTurnRequest request
    ) {
        return dialogueSessionService.nextTurn(sessionId, request);
    }

    @DeleteMapping("/{sessionId}/draft")
    public ResponseEntity<Void> clearDraft(@PathVariable Long sessionId) {
        dialogueSessionService.clearDraft(sessionId);
        return ResponseEntity.noContent().build();
    }
}
