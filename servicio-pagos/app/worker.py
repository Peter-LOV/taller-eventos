"""Proceso worker: consumidor de InventarioReservado + despachador del outbox. Ejecutar: python -m app.worker"""
import logging
import threading

from . import config, db, manejadores, mensajeria


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")
    db.inicializar()
    threading.Thread(target=mensajeria.despachar_outbox, name="outbox", daemon=True).start()
    mensajeria.consumir(config.COLA_INVENTARIO_RESERVADO, manejadores.manejar_inventario_reservado)


if __name__ == "__main__":
    main()
