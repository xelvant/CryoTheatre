// OUTLINE_MASK.FRAG — writes solid white into the selection mask.
#version 450

layout(location = 0) out vec4 outMask;

void main()
{
    outMask = vec4(1.0);
}
