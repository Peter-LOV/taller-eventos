package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/google/uuid"
)

// Sobre es el formato estandar de TODOS los eventos (ver docs/CONTRATOS.md).
type Sobre struct {
	EventID       string          `json:"eventId"`
	Tipo          string          `json:"tipo"`
	CorrelationID string          `json:"correlationId"`
	OcurridoEn    string          `json:"ocurridoEn"`
	Origen        string          `json:"origen"`
	Datos         json.RawMessage `json:"datos"`
}

// errPermanente marca un fallo que NO se arregla reintentando (mensaje invalido): va directo a la DLQ.
type errPermanente struct{ msg string }

func (e *errPermanente) Error() string { return e.msg }

func permanente(formato string, args ...any) error {
	return &errPermanente{msg: fmt.Sprintf(formato, args...)}
}

func esPermanente(err error) bool {
	var p *errPermanente
	return errors.As(err, &p)
}

// decodificar valida el sobre; cualquier defecto es PERMANENTE.
func decodificar(cuerpo []byte, tipoEsperado string) (Sobre, error) {
	var s Sobre
	if err := json.Unmarshal(cuerpo, &s); err != nil {
		return s, permanente("json invalido: %v", err)
	}
	if s.EventID == "" || s.Tipo == "" || s.CorrelationID == "" || len(s.Datos) == 0 {
		return s, permanente("sobre incompleto (eventId, tipo, correlationId y datos son obligatorios)")
	}
	if _, err := uuid.Parse(s.EventID); err != nil {
		return s, permanente("eventId no es un UUID: %q", s.EventID)
	}
	if _, err := uuid.Parse(s.CorrelationID); err != nil {
		return s, permanente("correlationId no es un UUID: %q", s.CorrelationID)
	}
	if s.Tipo != tipoEsperado {
		return s, permanente("tipo inesperado %q (se esperaba %q)", s.Tipo, tipoEsperado)
	}
	return s, nil
}

func nuevoSobre(tipo, correlationID string, datos any) (Sobre, error) {
	raw, err := json.Marshal(datos)
	if err != nil {
		return Sobre{}, err
	}
	return Sobre{
		EventID:       uuid.NewString(),
		Tipo:          tipo,
		CorrelationID: correlationID,
		OcurridoEn:    time.Now().UTC().Format(time.RFC3339Nano),
		Origen:        "servicio-inventario",
		Datos:         raw,
	}, nil
}
