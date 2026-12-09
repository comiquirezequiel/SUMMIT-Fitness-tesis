package com.summit.backend.model;

public enum TipoPlantillaFacial {
    ALTA,     // capturas del alta: la referencia del socio. Algunas se renuevan despacio con lecturas (RenovacionAlta)
    RECIENTE  // lectura de un ingreso sin dudas: se guardan las últimas (summit.facial.recientes-max)
}
