-- =====================================================================================================================
-- V13: cobro de solo la matrícula. Cuando un socio nuevo se adhiere al débito automático, Mercado Pago le cobra el
-- primer mes al autorizar (sin la matrícula): recepción cobra la matrícula aparte. Ese cobro no extiende la membresía
-- (la extiende el primer débito) y con él la matrícula ya no vuelve a corresponder. false en todos los cobros
-- anteriores.
-- =====================================================================================================================

    alter table pago_historial
       add column solo_matricula bit not null default 0;
