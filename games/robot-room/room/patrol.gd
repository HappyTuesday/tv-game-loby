extends Node2D

## Offset from the placed instance, in room coordinates.
@export var route := Vector2(0, 176)
@export_range(60, 600) var cycle_ticks := 300
var origin: Vector2

func _ready() -> void:
	origin = position

func advance(tick: int) -> void:
	position = origin + route * pingpong(2.0 * tick / cycle_ticks, 1.0)
