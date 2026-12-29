using System;
using System.Linq.Expressions;
using System.Reflection;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	private static Func<object, T> CompilePropertyGetter<T>(PropertyInfo prop)
	{
		MethodInfo getter = prop?.GetGetMethod(true);
		if (getter == null || prop.DeclaringType == null || getter.IsStatic
			|| getter.GetParameters().Length != 0 || getter.ReturnType == typeof(void)) return null;
		try {
			ParameterExpression target = Expression.Parameter(typeof(object), "target");
			Expression call = Expression.Call(Expression.Convert(target, prop.DeclaringType), getter);
			if (call.Type != typeof(T)) call = Expression.Convert(call, typeof(T));
			return Expression.Lambda<Func<object, T>>(call, target).Compile();
		} catch {
			return null;
		}
	}

	private static Action<object, T> CompilePropertySetter<T>(PropertyInfo prop)
	{
		MethodInfo setter = prop?.GetSetMethod(true);
		if (setter == null || prop.DeclaringType == null || setter.IsStatic
			|| setter.GetParameters().Length != 1) return null;
		try {
			ParameterExpression target = Expression.Parameter(typeof(object), "target");
			ParameterExpression value = Expression.Parameter(typeof(T), "value");
			Expression arg = prop.PropertyType == typeof(T) ? value : Expression.Convert(value, prop.PropertyType);
			Expression call = Expression.Call(Expression.Convert(target, prop.DeclaringType), setter, arg);
			return Expression.Lambda<Action<object, T>>(call, target, value).Compile();
		} catch {
			return null;
		}
	}

	private static Func<object, T> CompileZeroArgMethod<T>(MethodInfo method)
	{
		if (method == null || method.DeclaringType == null || method.IsStatic
			|| method.GetParameters().Length != 0 || method.ReturnType == typeof(void)) return null;
		try {
			ParameterExpression target = Expression.Parameter(typeof(object), "target");
			Expression call = Expression.Call(Expression.Convert(target, method.DeclaringType), method);
			if (call.Type != typeof(T)) call = Expression.Convert(call, typeof(T));
			return Expression.Lambda<Func<object, T>>(call, target).Compile();
		} catch {
			return null;
		}
	}

	private static Func<object, TArg, TRet> CompileOneArgMethod<TArg, TRet>(MethodInfo method)
	{
		if (method == null || method.DeclaringType == null || method.IsStatic
			|| method.ReturnType == typeof(void)) return null;
		ParameterInfo[] parameters = method.GetParameters();
		if (parameters.Length != 1) return null;
		try {
			ParameterExpression target = Expression.Parameter(typeof(object), "target");
			ParameterExpression arg = Expression.Parameter(typeof(TArg), "arg");
			Expression convertedArg = parameters[0].ParameterType == typeof(TArg) ? arg : Expression.Convert(arg, parameters[0].ParameterType);
			Expression call = Expression.Call(Expression.Convert(target, method.DeclaringType), method, convertedArg);
			if (call.Type != typeof(TRet)) call = Expression.Convert(call, typeof(TRet));
			return Expression.Lambda<Func<object, TArg, TRet>>(call, target, arg).Compile();
		} catch {
			return null;
		}
	}

	private static Func<object, T> CompileFieldGetter<T>(FieldInfo field)
	{
		if (field == null || field.DeclaringType == null || field.IsStatic) return null;
		try {
			ParameterExpression target = Expression.Parameter(typeof(object), "target");
			Expression access = Expression.Field(Expression.Convert(target, field.DeclaringType), field);
			if (access.Type != typeof(T)) access = Expression.Convert(access, typeof(T));
			return Expression.Lambda<Func<object, T>>(access, target).Compile();
		} catch {
			return null;
		}
	}
}
