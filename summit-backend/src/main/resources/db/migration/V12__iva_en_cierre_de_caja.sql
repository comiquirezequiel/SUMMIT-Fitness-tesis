-- =====================================================================================================================
-- V12: el cierre de caja guarda, como dato informativo, el neto y el IVA contenido de lo facturado con IVA en el turno
-- (facturas B autorizadas, menos sus notas de crédito). No entra en el arqueo: ese IVA es débito fiscal que se liquida
-- en la declaración jurada mensual, no plata que sale de la caja. Null en los cierres anteriores y en los turnos en que
-- no se facturó con IVA.
-- =====================================================================================================================

    alter table cierres_caja
       add column facturado_neto decimal(12,2),
       add column facturado_iva decimal(12,2),
       add column comprobantes_con_iva integer,
       add column facturacion_de_prueba bit;
