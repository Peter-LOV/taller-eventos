package main

import (
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

// rutas: API HTTP de consulta (evidencia de pruebas). Se expone por el Gateway como /api/inventario/...
func (a *App) rutas() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", a.health)
	mux.HandleFunc("GET /inventario/productos", a.listarProductos)
	mux.HandleFunc("GET /inventario/stock/{id}", a.stock)
	mux.HandleFunc("GET /inventario/reservas/{pedidoId}", a.reserva)
	return mux
}

func escribirJSON(w http.ResponseWriter, estado int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(estado)
	_ = json.NewEncoder(w).Encode(v)
}

func (a *App) health(w http.ResponseWriter, r *http.Request) {
	if err := a.db.Ping(r.Context()); err != nil {
		escribirJSON(w, http.StatusServiceUnavailable, map[string]string{"status": "DOWN", "error": err.Error()})
		return
	}
	escribirJSON(w, http.StatusOK, map[string]string{"status": "UP", "servicio": "servicio-inventario"})
}

type productoJSON struct {
	ID     int64  `json:"id"`
	Nombre string `json:"nombre"`
	Precio string `json:"precio"`
	Stock  int    `json:"stock"`
}

func (a *App) listarProductos(w http.ResponseWriter, r *http.Request) {
	filas, err := a.db.Query(r.Context(), `SELECT id, nombre, precio::text, stock FROM productos ORDER BY id`)
	if err != nil {
		escribirJSON(w, http.StatusServiceUnavailable, map[string]string{"error": err.Error()})
		return
	}
	defer filas.Close()
	productos := []productoJSON{}
	for filas.Next() {
		var p productoJSON
		if err := filas.Scan(&p.ID, &p.Nombre, &p.Precio, &p.Stock); err != nil {
			escribirJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
			return
		}
		productos = append(productos, p)
	}
	escribirJSON(w, http.StatusOK, map[string]any{"productos": productos})
}

func (a *App) stock(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil {
		escribirJSON(w, http.StatusUnprocessableEntity, map[string]string{"error": "el id debe ser numerico"})
		return
	}
	var p productoJSON
	err = a.db.QueryRow(r.Context(), `SELECT id, nombre, precio::text, stock FROM productos WHERE id = $1`, id).
		Scan(&p.ID, &p.Nombre, &p.Precio, &p.Stock)
	if errors.Is(err, pgx.ErrNoRows) {
		escribirJSON(w, http.StatusNotFound, map[string]string{"error": "producto inexistente"})
		return
	}
	if err != nil {
		escribirJSON(w, http.StatusServiceUnavailable, map[string]string{"error": err.Error()})
		return
	}
	escribirJSON(w, http.StatusOK, p)
}

type reservaJSON struct {
	PedidoID      string    `json:"pedidoId"`
	ProductoID    int64     `json:"productoId"`
	Cantidad      int       `json:"cantidad"`
	Estado        string    `json:"estado"`
	CreadoEn      time.Time `json:"creadoEn"`
	ActualizadoEn time.Time `json:"actualizadoEn"`
}

func (a *App) reserva(w http.ResponseWriter, r *http.Request) {
	pedidoID := r.PathValue("pedidoId")
	if _, err := uuid.Parse(pedidoID); err != nil {
		escribirJSON(w, http.StatusUnprocessableEntity, map[string]string{"error": "el pedidoId debe ser un UUID"})
		return
	}
	var v reservaJSON
	err := a.db.QueryRow(r.Context(), `SELECT pedido_id::text, producto_id, cantidad, estado, creado_en, actualizado_en
		FROM reservas WHERE pedido_id = $1::text::uuid`, pedidoID).
		Scan(&v.PedidoID, &v.ProductoID, &v.Cantidad, &v.Estado, &v.CreadoEn, &v.ActualizadoEn)
	if errors.Is(err, pgx.ErrNoRows) {
		escribirJSON(w, http.StatusNotFound, map[string]string{"error": "no existe reserva para ese pedido"})
		return
	}
	if err != nil {
		escribirJSON(w, http.StatusServiceUnavailable, map[string]string{"error": err.Error()})
		return
	}
	escribirJSON(w, http.StatusOK, v)
}
