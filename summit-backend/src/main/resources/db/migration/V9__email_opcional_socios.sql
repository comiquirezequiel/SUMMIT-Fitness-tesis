-- =====================================================================================================================
-- V9: el alta de socios ya no pide el email (los socios no entran al sistema). La columna pasa a admitir NULL; el
-- índice único sigue (MySQL permite varios NULL en un índice único). El personal lo sigue teniendo: es su usuario.
-- =====================================================================================================================

    alter table usuarios modify email varchar(100) null;
