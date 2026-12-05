@tool
extends Node2D

const ORIGIN := Vector2(84, 64)
const TILE := 88
const SIZE := Vector2i(10, 5)

func _draw() -> void:
	for y in SIZE.y:
		for x in SIZE.x:
			var center := ORIGIN + Vector2(x, y) * TILE
			var tile := Rect2(center - Vector2(43, 43), Vector2(86, 86))
			draw_rect(tile, Color("#295963") if (x + y) % 2 == 0 else Color("#28555f"))
			draw_line(tile.position + Vector2(4, 1), tile.position + Vector2(82, 1), Color("#47717a"), 2)
			draw_circle(tile.position + Vector2(7, 78), 2, Color("#456c75"))
