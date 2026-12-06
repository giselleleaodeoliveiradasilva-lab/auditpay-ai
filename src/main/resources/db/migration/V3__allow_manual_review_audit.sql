-- Revisão manual: a trilha de auditoria passa a aceitar decisões de analistas.
ALTER TABLE risk_assessment_audit DROP CONSTRAINT ck_audit_source;

ALTER TABLE risk_assessment_audit
    ADD CONSTRAINT ck_audit_source CHECK (decision_source IN ('HARD_RULES', 'AI', 'AI_FALLBACK', 'MANUAL_REVIEW'));
