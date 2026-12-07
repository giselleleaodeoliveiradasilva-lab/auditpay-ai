-- Revisão manual autenticada: quem decidiu (o "sub" do token do analista) entra na trilha de auditoria.
-- Nulo para as decisões automáticas e para revisões gravadas antes desta versão.
ALTER TABLE risk_assessment_audit ADD COLUMN decided_by VARCHAR(255);

-- Fila do analista: transações por status, das mais antigas para as mais novas.
CREATE INDEX idx_transactions_status_created_at ON transactions (status, created_at);
